package dev.quantumink.hermesgadget.mobile

import android.content.Context
import androidx.core.content.edit

/** Profile keys (catalog identifiers) only: no endpoints, tokens or settings are stored here. */
internal interface RelayDefaultsStore {
    var seeded: Boolean
    var known: Set<String>
    var defaulted: Set<String>
}

internal class SharedPrefsRelayDefaultsStore(context: Context) : RelayDefaultsStore {
    private val prefs = context.applicationContext.getSharedPreferences("relay_defaults", Context.MODE_PRIVATE)

    override var seeded: Boolean
        get() = prefs.getBoolean("seeded", false)
        set(value) = prefs.edit { putBoolean("seeded", value) }
    override var known: Set<String>
        get() = prefs.getStringSet("known", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("known", value.toSet()) }
    override var defaulted: Set<String>
        get() = prefs.getStringSet("defaulted", emptySet()).orEmpty().toSet()
        set(value) = prefs.edit { putStringSet("defaulted", value.toSet()) }
}

/**
 * Saved conversations start on for profiles the phone first sees after the 0.2.8 upgrade. Profiles that already existed
 * keep their setting. The first run records the profile keys already stored; later keys default on once.
 */
internal class RelayDefaults(private val store: RelayDefaultsStore) {
    /** [storedCatalogKeys] null means the stored catalog could not be read yet: nothing is recorded; try next start. */
    @Synchronized
    fun seedIfNeeded(storedCatalogKeys: Collection<String>?) {
        if (store.seeded || storedCatalogKeys == null) return
        store.known = storedCatalogKeys.toSet()
        store.seeded = true
    }

    @Synchronized
    fun shouldDefaultOn(profileKey: String): Boolean =
        store.seeded && profileKey !in store.known && profileKey !in store.defaulted

    @Synchronized
    fun markDefaulted(profileKey: String) {
        store.defaulted = store.defaulted + profileKey
    }
}

internal enum class RelayDefaultAction { NONE, ENABLE, MARK }

/**
 * The per-open decision. A new profile asks for saved conversations on each open until it is settled: Relay is on, the
 * 16-enrollment cap refused it, or the user chose either way. Settled profiles are marked and never asked again.
 */
internal fun relayDefaultAction(
    shouldDefault: Boolean,
    tls: Boolean,
    enabledNow: Boolean,
    capRefused: Boolean,
    userChose: Boolean
): RelayDefaultAction = when {
    !shouldDefault -> RelayDefaultAction.NONE
    enabledNow || capRefused || userChose -> RelayDefaultAction.MARK
    !tls -> RelayDefaultAction.NONE
    else -> RelayDefaultAction.ENABLE
}
