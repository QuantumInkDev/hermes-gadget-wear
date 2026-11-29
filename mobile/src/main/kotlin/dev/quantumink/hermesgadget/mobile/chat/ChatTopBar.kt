package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.quantumink.hermesgadget.mobile.CatalogRepository
import dev.quantumink.hermesgadget.mobile.DirectoryPortrait
import dev.quantumink.hermesgadget.mobile.PhoneConversationState
import dev.quantumink.hermesgadget.mobile.R
import dev.quantumink.hermesgadget.mobile.speakerName
import dev.quantumink.hermesgadget.protocol.CatalogPage

/** The portrait is always a square on the phone; only the watch face is round. */
internal val PortraitShape = RoundedCornerShape(10.dp)

/** True while the status line reads a connection state, so a tap on it opens the connection sheet. */
internal fun statusOpensSheet(status: String): Boolean = status == "Offline" || status == "Connecting…"

@Composable
internal fun ChatTopBar(
    state: PhoneConversationState,
    page: CatalogPage?,
    status: String,
    back: () -> Unit,
    openProfile: () -> Unit,
    openConversations: () -> Unit,
    openConnection: () -> Unit,
    menu: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val name = speakerName(state.profile?.label, page?.profile?.name)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(back) { Icon(painterResource(R.drawable.ic_back), "Back to profiles") }
        Row(
            Modifier.weight(1f).clickable(onClickLabel = "Open profile", role = Role.Button, onClick = openProfile),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (page != null) {
                DirectoryPortrait(
                    CatalogRepository.get(LocalContext.current),
                    page,
                    Modifier.padding(end = 12.dp),
                    size = 44.dp,
                    shape = PortraitShape
                )
            }
            Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                Text(
                    name,
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    status,
                    Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }.let {
                        if (statusOpensSheet(status)) {
                            it.clickable(onClickLabel = "Connection details", role = Role.Button, onClick = openConnection)
                        } else {
                            it
                        }
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(openConversations) {
            Icon(painterResource(R.drawable.ic_conversations), "Conversations")
        }
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { menu() }
    }
}
