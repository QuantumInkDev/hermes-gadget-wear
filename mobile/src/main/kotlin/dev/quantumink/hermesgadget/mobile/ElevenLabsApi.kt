package dev.quantumink.hermesgadget.mobile

import dev.quantumink.hermesgadget.protocol.ClientSpeech
import dev.quantumink.hermesgadget.protocol.OggOpus
import dev.quantumink.hermesgadget.protocol.SpeechRequest
import java.io.OutputStream
import java.net.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

interface SpeechSink {
    fun start(format: String, header: ByteArray?)
    fun packet(bytes: ByteArray)
    fun finish()
}

class SpeechFailure(message: String) : Exception(message)
data class SpeechQuota(val remaining: Long?)

/** Client speech with no server model: renders Voice Design voices as designed. */
private const val DEFAULT_MODEL = "eleven_v3"

/** Fixed production HTTPS origin; test-only injection allows isolated TLS fixtures. No logging or retries. */
class ElevenLabsApi internal constructor(
    private val origin: HttpUrl = "https://api.elevenlabs.io/".toHttpUrl(),
    client: OkHttpClient = OkHttpClient()
) : AutoCloseable {
    private val client = client.newBuilder().dispatcher(okhttp3.Dispatcher())
        .connectionPool(okhttp3.ConnectionPool()).proxy(Proxy.NO_PROXY).followRedirects(false)
        .followSslRedirects(
            false
        ).retryOnConnectionFailure(false).connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS).callTimeout(75, TimeUnit.SECONDS).build()
    private fun checked(code: Int) {
        if (code in 200..299) return
        throw SpeechFailure(
            when (code) {
                401 -> "Key rejected."
                403 -> "Key permission or subscription does not allow this request."
                429 -> "Provider quota or rate limit reached."
                else -> "Speech provider request failed."
            }
        )
    }
    fun quota(key: String): SpeechQuota {
        require(key.isNotEmpty())
        val request = Request.Builder().url(
            origin.newBuilder().addPathSegments("v1/user/subscription").build()
        ).header("xi-api-key", key).build()
        client.newCall(request).apply {
            timeout().timeout(15, TimeUnit.SECONDS)
        }.execute().use { response ->
            checked(response.code)
            val body = requireNotNull(response.body)
            val data = body.source().apply {
                require(request(65537).not() && buffer.size <= 65536)
            }.readUtf8()
            val json = Json.parseToJsonElement(data).jsonObject
            val used = json["character_count"]?.jsonPrimitive?.longOrNull
            val limit = json["character_limit"]?.jsonPrimitive?.longOrNull
            return SpeechQuota(
                if (used != null && limit != null && used >= 0 &&
                    limit >= 0
                ) {
                    (limit - used).coerceAtLeast(0)
                } else {
                    null
                }
            )
        }
    }
    override fun close() {
        // Evicting the pool closes TLS sockets, which is network I/O. RelayService.onDestroy calls this
        // on the main thread, and doing it there threw NetworkOnMainThreadException and killed the
        // whole app, leaving the watch with no relay (0.2.2 and earlier).
        Thread({
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
        }, "speech-api-close").apply { isDaemon = true }.start()
    }
    fun stream(
        settings: SpeechSettings,
        request: SpeechRequest,
        output: OutputStream,
        onCall: (Call) -> Unit
    ) {
        stream(
            settings,
            request,
            object : SpeechSink {
                override fun start(format: String, header: ByteArray?) {
                    ClientSpeech.start(output, format, header)
                }
                override fun packet(bytes: ByteArray) = ClientSpeech.packet(output, bytes)
                override fun finish() = ClientSpeech.finish(output)
            },
            onCall
        )
    }

    internal fun speechModel(settings: SpeechSettings, request: SpeechRequest): String =
        if (settings.voice.isEmpty() && request.voice.isNotEmpty()) {
            request.model.ifEmpty { DEFAULT_MODEL }
        } else {
            DEFAULT_MODEL
        }

    fun stream(
        settings: SpeechSettings,
        request: SpeechRequest,
        sink: SpeechSink,
        onCall: (Call) -> Unit
    ) {
        require(settings.mode != SpeechMode.SERVER && settings.key.isNotEmpty())
        val voice = settings.voice.ifEmpty { request.voice }
        if (!voice.matches(
                Regex("[a-zA-Z0-9_-]{1,128}")
            )
        ) {
            throw SpeechFailure("Choose a voice in the phone companion.")
        }
        val url = origin.newBuilder().addPathSegments(
            "v1/text-to-speech"
        ).addPathSegment(voice).addPathSegment("stream")
            .addQueryParameter(
                "output_format",
                if (request.format ==
                    "opus"
                ) {
                    "opus_48000_32"
                } else {
                    "pcm_16000"
                }
            ).build()
        val json =
            buildJsonObject {
                put("text", request.text)
                // The same voice id is a different speaker on another model, so the server's own voice
                // is rendered with the model the server names (what the watch and the board play).
                // Without one, or for a voice chosen on this phone:
                // eleven_v3 renders Voice Design voices as designed; multilingual_v2 made them sound
                // like a different speaker (Kitana came out as an older British woman).
                put("model_id", speechModel(settings, request))
            }
        val call = client.newCall(
            Request.Builder().url(url).header("xi-api-key", settings.key)
                .post(json.toString().toRequestBody("application/json".toMediaType())).build()
        )
        onCall(call)
        call.execute().use { response ->
            checked(response.code)
            val body = requireNotNull(response.body)
            require(body.contentType()?.subtype != "json")
            val limit = if (request.format == "opus") 4L * 1024 * 1024 else 3000L * 640
            require(body.contentLength() <= limit)
            var frames = 0
            val started = System.nanoTime()
            var header: ByteArray? = null
            var begun = false
            fun packet(bytes: ByteArray) {
                require(!call.isCanceled() && ++frames <= 3000)
                val ahead = frames * 20000000L - (System.nanoTime() - started) - 200000000L
                if (ahead > 0) TimeUnit.NANOSECONDS.sleep(ahead)
                check(!call.isCanceled())
                if (!begun) {
                    sink.start(request.format, header)
                    begun = true
                }
                sink.packet(bytes)
            }
            val input = body.byteStream()
            if (request.format == "opus") {
                OggOpus.read(input, { header = it }, ::packet)
            } else {
                while (true) {
                    val buffer = ByteArray(640)
                    var count = 0
                    while (count < buffer.size) {
                        val read = input.read(buffer, count, buffer.size - count)
                        if (read < 0) break
                        if (read == 0) continue
                        count += read
                    }
                    if (count == 0) break
                    require(count % 2 == 0)
                    packet(buffer.copyOf(count))
                }
            }
            require(frames > 0)
            sink.finish()
        }
    }
}
