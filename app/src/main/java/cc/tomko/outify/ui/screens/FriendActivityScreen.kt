package cc.tomko.outify.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import cc.tomko.outify.R
import cc.tomko.outify.data.repository.FriendActivity
import cc.tomko.outify.ui.components.SettingsScaffold
import cc.tomko.outify.ui.components.SmartImage
import cc.tomko.outify.ui.components.player.relativeTime
import cc.tomko.outify.ui.viewmodel.FriendActivityViewModel
import kotlinx.coroutines.delay

private const val REFRESH_MS = 60_000L

@Composable
fun FriendActivityScreen(
    viewModel: FriendActivityViewModel,
    onNavigateBack: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Only while the screen is visible.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                viewModel.refresh()
                delay(REFRESH_MS)
            }
        }
    }
    SettingsScaffold(title = stringResource(R.string.friends_title), onNavigateBack = onNavigateBack) {
        val friends = state.friends
        if (friends == null && !state.failed) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        }
        if (state.failed) {
            item {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.friends_error)) },
                    trailingContent = {
                        TextButton(onClick = viewModel::retry) { Text(stringResource(R.string.friends_retry)) }
                    })
            }
        }
        if (friends?.isEmpty() == true) {
            item {
                Text(
                    stringResource(R.string.friends_empty),
                    Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyLarge
                )
            }
        }
        friends.orEmpty().forEach { friend ->
            item(key = friend.userUri) {
                FriendRow(friend, { onOpenProfile(friend.userUri) }) { viewModel.play(friend.trackUri) }
            }
        }
    }
}

@Composable
private fun FriendRow(friend: FriendActivity, onOpenProfile: () -> Unit, onPlay: () -> Unit) {
    val openProfile = Modifier.clickable(
        onClickLabel = stringResource(R.string.friends_open_profile),
        onClick = onOpenProfile
    )
    ListItem(
        headlineContent = { Text(friend.userName, openProfile) },
        supportingContent = {
            Text(listOf(friend.trackName, friend.artistName).filter { it.isNotEmpty() }.joinToString(" · "))
        },
        leadingContent = {
            SmartImage(url = friend.userImageUrl, modifier = openProfile, imageSize = 48.dp, shape = CircleShape)
        },
        trailingContent = { Text(relativeTime(friend.timestampMs)) },
        modifier = Modifier.clickable(onClickLabel = stringResource(R.string.friends_play), onClick = onPlay)
    )
}
