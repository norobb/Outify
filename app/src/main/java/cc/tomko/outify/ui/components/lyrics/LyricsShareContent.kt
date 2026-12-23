package cc.tomko.outify.ui.components.lyrics

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import cc.tomko.outify.ALBUM_COVER_URL
import cc.tomko.outify.R
import cc.tomko.outify.core.model.CoverSize
import cc.tomko.outify.core.model.LyricLine
import cc.tomko.outify.core.model.Track
import cc.tomko.outify.core.model.getCover
import cc.tomko.outify.ui.extractGradientColors
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Own class so it can sit next to the debug build's plain FileProvider in the merged manifest. */
class LyricsShareProvider : FileProvider()

/** Track and lines as they were when sharing started, so a track change does not swap them. */
data class LyricsShareSnapshot(
    val track: Track,
    val lines: List<LyricLine>,
    val preselected: Int?,
)

private class CardArt(val cover: ImageBitmap?, val colors: List<Color>)

/** Line selection, then card preview. Back goes one step; [onExit] returns to the lyrics. */
@Composable
fun LyricsShareContent(
    snapshot: LyricsShareSnapshot,
    onExit: () -> Unit,
) {
    var selected by remember { mutableStateOf(setOfNotNull(snapshot.preselected)) }
    var preview by remember { mutableStateOf(false) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = ((snapshot.preselected ?: 0) - 2).coerceAtLeast(0)
    )
    val back = { if (preview) preview = false else onExit() }

    BackHandler(onBack = back)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = back) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.common_back)
                )
            }
            Text(
                text = stringResource(
                    if (preview) R.string.lyrics_share_preview else R.string.lyrics_share_select
                ),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
            if (!preview) {
                Text("${selected.size}/$MAX_SHARE_LINES")
            }
        }

        Spacer(Modifier.height(12.dp))

        if (preview) {
            CardPreview(
                track = snapshot.track,
                lines = selected.sorted().map { snapshot.lines[it].text.trim() },
                modifier = Modifier.weight(1f)
            )
        } else {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f)
            ) {
                itemsIndexed(snapshot.lines) { index, line ->
                    val checked = index in selected
                    val enabled = checked || selected.size < MAX_SHARE_LINES
                    Text(
                        text = line.text.trim(),
                        style = MaterialTheme.typography.titleMedium,
                        color = when {
                            checked -> MaterialTheme.colorScheme.onPrimaryContainer
                            enabled -> MaterialTheme.colorScheme.onSurface
                            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (checked) MaterialTheme.colorScheme.primaryContainer
                                else Color.Transparent
                            )
                            .toggleable(
                                value = checked,
                                enabled = enabled,
                                role = Role.Checkbox,
                                onValueChange = { selected = toggleShareLine(selected, index) }
                            )
                            .padding(12.dp)
                    )
                }
            }
            Button(
                onClick = { preview = true },
                enabled = selected.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            ) {
                Text(stringResource(R.string.lyrics_share_preview))
            }
        }
    }
}

@Composable
private fun CardPreview(
    track: Track,
    lines: List<String>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var sharing by remember { mutableStateOf(false) }
    // null while loading; a missing cover still gives a card
    val art by produceState<CardArt?>(null, track) { value = loadCardArt(context, track) }

    Column(modifier = modifier) {
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            val loaded = art
            if (loaded == null) {
                CircularProgressIndicator()
            } else {
                BoxWithConstraints {
                    // Same layout on every device: 360 dp wide, system font scale ignored.
                    // shortcut: the PNG is as large as the preview; render offscreen at a
                    // fixed width if that turns out too small.
                    CompositionLocalProvider(
                        LocalDensity provides Density(constraints.maxWidth / 360f, fontScale = 1f)
                    ) {
                        LyricsCard(
                            track = track,
                            lines = lines,
                            art = loaded,
                            modifier = Modifier.drawWithContent {
                                layer.record { this@drawWithContent.drawContent() }
                                drawLayer(layer)
                            }
                        )
                    }
                }
            }
        }
        Button(
            onClick = {
                sharing = true
                scope.launch {
                    try {
                        shareImage(context, layer.toImageBitmap().asAndroidBitmap())
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Toast.makeText(context, R.string.lyrics_share_failed, Toast.LENGTH_SHORT)
                            .show()
                    } finally {
                        sharing = false
                    }
                }
            },
            enabled = art != null && !sharing,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp)
        ) {
            Text(stringResource(R.string.common_share))
        }
    }
}

@Composable
private fun LyricsCard(
    track: Track,
    lines: List<String>,
    art: CardArt,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(art.colors))
            .padding(24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            art.cover?.let {
                Image(
                    bitmap = it,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(8.dp))
                )
                Spacer(Modifier.width(12.dp))
            }
            Column {
                Text(
                    text = track.name,
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = track.artists.joinToString { it.name },
                    color = Color.White,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        lines.forEach {
            Spacer(Modifier.height(16.dp))
            Text(
                text = it,
                color = Color.White,
                fontSize = 24.sp,
                lineHeight = 30.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(24.dp))
        Text("Outify", color = Color.White, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

private suspend fun loadCardArt(context: Context, track: Track): CardArt {
    val cover = track.album?.let { it.getCover(CoverSize.LARGE) ?: it.covers.firstOrNull() }
    // software bitmap: Palette and the card capture cannot read hardware bitmaps
    val bitmap = cover?.let {
        context.imageLoader.execute(
            ImageRequest.Builder(context)
                .data(ALBUM_COVER_URL + it.uri)
                .allowHardware(false)
                .build()
        ).image?.toBitmap()
    }
    val colors = withContext(Dispatchers.Default) {
        bitmap?.extractGradientColors() ?: listOf(Color(0xFF595959), Color(0xFF0D0D0D))
    }
    return CardArt(bitmap?.asImageBitmap(), colors.map { it.darkenedForWhiteText() })
}

private suspend fun shareImage(context: Context, bitmap: Bitmap) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "lyrics_share").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        File(dir, "lyrics-${System.currentTimeMillis()}.png").also { file ->
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, null))
}
