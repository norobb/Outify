package cc.tomko.outify.services

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.util.Log
import cc.tomko.outify.R
import cc.tomko.outify.core.AuthManager
import cc.tomko.outify.core.model.OutifyUri
import cc.tomko.outify.core.spirc.SpircWrapper
import cc.tomko.outify.data.repository.LikedRepository
import dagger.hilt.android.AndroidEntryPoint
import jakarta.inject.Inject

@AndroidEntryPoint
class LikedTileService : TileService() {
    @Inject
    lateinit var spircWrapper: SpircWrapper

    @Inject
    lateinit var likedRepository: LikedRepository

    @Inject
    lateinit var authManager: AuthManager

    override fun onClick() {
        super.onClick()

        qsTile.label = getString(R.string.common_play_liked_tracks)
        qsTile.state = Tile.STATE_UNAVAILABLE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            qsTile.subtitle = getString(R.string.common_loading)
        }
        qsTile.updateTile()

        // The tap may have started the app, so Spotify can still be connecting.
        spircWrapper.runWhenUsable("tile") {
            val success = spircWrapper.shuffleLoad(OutifyUri.Liked.toUriString())
            qsTile.state = if (success) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                qsTile.subtitle =
                    if (success) getString(R.string.tile_playing) else getString(R.string.common_error)
            }
            if (!success) {
                Log.w("LikedTileService", "shuffleLoad returned false")
            }
            qsTile.updateTile()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        qsTile.label = getString(R.string.common_play_liked_tracks)
        qsTile.state = if (spircWrapper.isUsable) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            qsTile.subtitle = if (authManager.hasCachedCredentials())
                resources.getQuantityString(R.plurals.count_songs, likedRepository.likedCountState.value, likedRepository.likedCountState.value)
            else
                getString(R.string.tile_login_first)
        }
        qsTile.updateTile()
    }
}
