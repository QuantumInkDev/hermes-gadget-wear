package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.R

internal fun BannerAction.label(): String = when (this) {
    BannerAction.REVIEW -> "Review"
    BannerAction.ALLOW_AGAIN -> "Allow again"
    BannerAction.CONNECT -> "Connect"
    BannerAction.CHECK_AGAIN -> "Check again"
    BannerAction.SAVE_AGAIN -> "Save again"
    BannerAction.REFRESH -> "Retry refresh"
    BannerAction.SHOW -> "Show"
}

/** The one banner slot: only the first thing that needs attention. Pairing is information; the rest are problems. */
@Composable
internal fun BannerSlot(
    banner: ChatBanner?,
    onAction: (BannerAction) -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (banner == null) return
    val problem = banner.kind != BannerKind.PAIRING
    val container = if (problem) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = if (problem) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val focus = remember { FocusRequester() }
    // The profile-changed review takes focus: nothing is sent until it is reviewed.
    LaunchedEffect(banner.kind) {
        if (banner.kind == BannerKind.PROFILE_CHANGED) runCatching { focus.requestFocus() }
    }
    Surface(
        onClick = onOpen,
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        shape = RoundedCornerShape(16.dp),
        color = container,
        contentColor = content
    ) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                painterResource(R.drawable.ic_warning),
                null,
                Modifier.size(20.dp),
                tint = if (problem) content else MaterialTheme.colorScheme.primary
            )
            Text(
                banner.text,
                Modifier.weight(1f).padding(horizontal = 12.dp),
                style = MaterialTheme.typography.bodyMedium
            )
            banner.action?.let { action ->
                TextButton(
                    { onAction(action) },
                    Modifier.focusRequester(focus),
                    colors = ButtonDefaults.textButtonColors(contentColor = if (problem) content else MaterialTheme.colorScheme.primary)
                ) { Text(action.label()) }
            }
        }
    }
}
