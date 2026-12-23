package cc.tomko.outify.ui.widgets

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.action.clickable
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.padding
import cc.tomko.outify.core.home.HomeItem
import cc.tomko.outify.core.home.NativeHomeFeedClient
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.metadata.Metadata
import cc.tomko.outify.ui.components.GlanceSmartImage
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RecommendationsWidgetEntryPoint {
    fun spircWrapper(): SpircWrapper
    fun homeFeed(): NativeHomeFeedClient
    fun metadata(): Metadata
}

/** Home screen widget with up to four recommended albums/playlists; a tap plays one. */
class RecommendationsWidget : GlanceAppWidget() {
    private data class Pick(val uri: String, val cover: Bitmap?)

    companion object {
        /** Last feed the app showed; spares the widget its own network round trip. */
        @Volatile
        var cached: List<HomeItem> = emptyList()
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val ep = EntryPointAccessors.fromApplication(
            context.applicationContext, RecommendationsWidgetEntryPoint::class.java
        )
        // Not signed in or offline: the widget stays empty instead of crashing.
        val picks = runCatching {
            val items = cached.ifEmpty {
                val feed = ep.homeFeed().home(ep.metadata().getCollectionSession())
                feed.pickedAlbums + feed.recent + feed.sections.flatMap { it.items }
            }
            items
                .filter { it.kind == "album" || it.kind == "playlist" }
                .distinctBy { it.uri }.take(4)
                .map { item ->
                    val cover = item.imageUrl?.let {
                        context.imageLoader.execute(
                            ImageRequest.Builder(context).data(it).allowHardware(false).size(300).build()
                        ).image?.toBitmap()
                    }
                    Pick(item.uri, cover)
                }
        }.getOrDefault(emptyList())

        provideContent {
            GlanceTheme {
                Row(
                    modifier = GlanceModifier.fillMaxSize().padding(8.dp)
                        .background(GlanceTheme.colors.background)
                        .cornerRadius(android.R.dimen.system_app_widget_background_radius)
                ) {
                    picks.forEach { Tile(it, ep.spircWrapper()) }
                }
            }
        }
    }

    @Composable
    private fun Tile(pick: Pick, spirc: SpircWrapper) {
        GlanceSmartImage(
            pick.cover,
            modifier = GlanceModifier.padding(end = 4.dp)
                .cornerRadius(android.R.dimen.system_app_widget_inner_radius)
                .clickable { spirc.runWhenUsable("widget") { spirc.load(OutifyUri.fromUriString(pick.uri)) } },
            size = 72.dp
        )
    }
}

class RecommendationsWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RecommendationsWidget()
}
