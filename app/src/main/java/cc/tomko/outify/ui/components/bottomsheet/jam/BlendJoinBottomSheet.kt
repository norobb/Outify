package cc.tomko.outify.ui.components.bottomsheet.jam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import cc.tomko.outify.R

/** Asks before joining a Spotify Blend; [error] shows why the last attempt failed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BlendJoinBottomSheet(
    joining: Boolean,
    error: String?,
    onJoin: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.blend_join_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.blend_join_message), style = MaterialTheme.typography.bodyMedium)
            if (error != null) {
                Text(
                    error,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Start,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(shapes = ButtonDefaults.shapes(), onClick = onJoin, enabled = !joining, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(if (joining) R.string.jam_joining else R.string.blend_join_button))
            }
        }
    }
}
