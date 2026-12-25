package cc.tomko.outify.services

import android.content.ComponentName
import android.os.Bundle
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.legacy.MediaBrowserCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cc.tomko.outify.OutifyApplication
import cc.tomko.outify.core.spirc.SpircState
import cc.tomko.outify.data.database.PlaylistEntity
import cc.tomko.outify.data.database.TrackEntity
import cc.tomko.outify.data.database.history.PlayHistoryEntity
import cc.tomko.outify.ui.widgets.RecommendationsWidgetEntryPoint
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Browses Outify over the MediaBrowserCompat protocol, like Android Auto does, while the
 * Spotify session is down. Needs a device where the debug app is not signed in.
 */
@UnstableApi
@RunWith(AndroidJUnit4::class)
class AndroidAutoBrowseTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as OutifyApplication
    private lateinit var browser: MediaBrowserCompat
    private lateinit var savedUris: List<String>

    @Before
    fun setUp() {
        runBlocking {
            val now = System.currentTimeMillis()
            app.database.trackDao().insertAll(TRACKS.map { id ->
                TrackEntity(id, "spotify:track:$id", "Song $id", null, null, null, 200_000, false, 0, false, now, now)
            })
            TRACKS.forEachIndexed { i, id ->
                app.database.playHistoryDao().insert(
                    PlayHistoryEntity(
                        uri = "spotify:track:$id", name = "Song $id", artistId = "autotest", artistName = "Artist",
                        imageUrl = null, durationMs = 200_000, playedAt = now + i,
                    )
                )
            }
            app.database.playlistDao().upsertPlaylist(
                PlaylistEntity(PLAYLIST, "spotify:playlist:$PLAYLIST", "me", "1", "Road trip", "", "", false, false, now)
            )
            savedUris = app.settingsRepository.cachedUris.first()
            app.settingsRepository.saveCachedUris(listOf("spotify:playlist:$PLAYLIST"))
            withTimeout(30_000) { app.spircController.state.first { it == SpircState.Failed } }
        }
        val connected = CountDownLatch(1)
        instrumentation.runOnMainSync {
            browser = MediaBrowserCompat(app, ComponentName(app, PlaybackService::class.java),
                object : MediaBrowserCompat.ConnectionCallback() {
                    override fun onConnected() = connected.countDown()
                }, null)
            browser.connect()
        }
        assertTrue("browser did not connect", connected.await(10, TimeUnit.SECONDS))
    }

    @After
    fun tearDown() {
        instrumentation.runOnMainSync { browser.disconnect() }
        runBlocking { app.settingsRepository.saveCachedUris(savedUris) }
        app.database.openHelper.writableDatabase.apply {
            execSQL("DELETE FROM play_history WHERE artistId = 'autotest'")
            execSQL("DELETE FROM playlists WHERE id = '$PLAYLIST'")
            TRACKS.forEach { execSQL("DELETE FROM tracks WHERE id = '$it'") }
        }
    }

    @Test
    fun everyTabHasItemsWhileTheSessionIsDown() {
        val tabs = children(browser.root)
        val recent = titles(PlaybackService.RECENT)
        val playlists = titles(PlaybackService.PLAYLIST)
        val home = titles(MediaLibrarySessionCallback.HOME)

        assertEquals(TRACKS.reversed().map { "Song $it" }, recent.take(TRACKS.size))
        assertEquals(listOf("Road trip"), playlists)
        assertTrue("Home lacks what is on the phone: $home", home.containsAll(recent + playlists))

        assertEquals(4, tabs.size)
        // Android Auto cuts longer tab titles off.
        tabs.forEach { assertTrue("${it.description.title}", it.description.title!!.length <= 9) }
    }

    @Test
    fun openTabReloadsWhenTheSessionIsBack() {
        val loads = LinkedBlockingQueue<Int>()
        val callback = object : MediaBrowserCompat.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String?, children: List<MediaBrowserCompat.MediaItem>?, options: Bundle?) {
                loads.add(children.orEmpty().size)
            }
        }
        val spirc = EntryPointAccessors.fromApplication(app, RecommendationsWidgetEntryPoint::class.java).spircWrapper()
        instrumentation.runOnMainSync { browser.subscribe(PlaybackService.PLAYLIST, Bundle.EMPTY, callback) }
        assertEquals(1, loads.poll(15, TimeUnit.SECONDS))
        try {
            instrumentation.runOnMainSync { spirc.onStateChanged(SpircState.Ready) }
            assertEquals("no reload", 1, loads.poll(15, TimeUnit.SECONDS))
        } finally {
            instrumentation.runOnMainSync { spirc.onStateChanged(SpircState.Failed) }
        }
    }

    private fun titles(parentId: String) = children(parentId).map { it.description.title.toString() }

    private fun children(parentId: String): List<MediaBrowserCompat.MediaItem> {
        val loaded = CountDownLatch(1)
        var result = emptyList<MediaBrowserCompat.MediaItem>()
        val callback = object : MediaBrowserCompat.SubscriptionCallback() {
            override fun onChildrenLoaded(parentId: String?, children: List<MediaBrowserCompat.MediaItem>?, options: Bundle?) {
                result = children.orEmpty()
                loaded.countDown()
            }

            override fun onError(parentId: String?) = loaded.countDown()
        }
        instrumentation.runOnMainSync { browser.subscribe(parentId, Bundle.EMPTY, callback) }
        assertTrue("$parentId did not load", loaded.await(15, TimeUnit.SECONDS))
        instrumentation.runOnMainSync { browser.unsubscribe(parentId, callback) }
        println("AUTO $parentId -> ${result.map { it.description.title }}")
        return result
    }

    private companion object {
        val TRACKS = listOf("autotest0000000000000a", "autotest0000000000000b", "autotest0000000000000c")
        const val PLAYLIST = "autotest0000000000000p"
    }
}
