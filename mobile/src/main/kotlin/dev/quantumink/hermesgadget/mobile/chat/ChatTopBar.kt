package dev.quantumink.hermesgadget.mobile.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
        val toSheet = statusOpensSheet(state)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            if (page != null) {
                // The portrait always opens the profile, so it stays reachable when the name cell opens the sheet.
                Box(
                    Modifier.size(48.dp).clickable(
                        onClickLabel = "Open profile",
                        role = Role.Button,
                        onClick = openProfile
                    ),
                    contentAlignment = Alignment.Center
                ) {
                    DirectoryPortrait(
                        CatalogRepository.get(LocalContext.current),
                        page,
                        size = 44.dp,
                        shape = PortraitShape
                    )
                }
            }
            Column(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable(
                    onClickLabel = if (toSheet) "Connection details" else "Open profile",
                    role = Role.Button,
                    onClick = if (toSheet) openConnection else openProfile
                ).padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    name,
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    status,
                    Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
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
