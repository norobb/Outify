# Android Auto, voice play, widget and shortcuts

All of these sit on the existing `PlaybackService` (Media3 `MediaLibrarySession`);
nothing here has its own player.

## Android Auto
`res/xml/automotive_app_desc.xml` declares Outify as a media app; the browse
tree lives in `services/MediaLibrarySessionCallback.kt`.

| Root | Content |
|---|---|
| For you | recently played, picked albums and the home feed's albums, playlists and tracks (up to 40) |
| Recent | the last played tracks from the [local listening history](./LISTENING_HISTORY.md) (up to 30) |
| Liked | the liked songs, played in the liked songs context |
| Playlists | the user's playlists; names are resolved 8 at a time |

- Tab titles stay at nine characters or fewer; Android Auto cuts longer ones off.
- **Without a Spotify session** (dead zone, app just started) no tab is empty:
  Recent and Playlists come from the database, For you falls back to both, and
  a request waits at most 10 s for Spotify. Browsing restarts a failed session;
  once it is up, For you and Playlists are announced as changed and reload.
  `SpircController` keeps retrying a lost session while there is a network
  (2 s up to every 5 min).
- Albums, playlists and artists open as pages. An artist page has the top 10
  tracks (played in the artist context) and up to 20 albums and singles.
- Android Auto asks for every child at once (`Int.MAX_VALUE`); pages are capped
  at 200 items, and IDs are paged before any metadata is resolved.
- The "suggested" root (Android Auto's start screen) shows up to 10 playable
  recommendations; the "recent" root lists recently played items.
- Media IDs are `"<context uri>#<track uri>"`, so a track starts inside its
  album, playlist or liked songs and the queue continues from there.
- Search returns up to 5 artists, 15 tracks, 8 albums and 8 playlists.
- Like, radio, shuffle and repeat are custom session commands.

## Voice play
"Play … on Outify" from Google Assistant or Gemini arrives as
`MEDIA_PLAY_FROM_SEARCH` at `VoicePlayActivity` (no UI) or as
`onSetMediaItems` in Android Auto. `services/VoiceSearch.kt` reads the
structured extras first (playlist, title + artist, album + artist, artist,
genre), then the free text. Words like *podcast*, *episode*, *album*,
*playlist* or *radio* pick the result type and are taken out of the query.
The first match plays; an empty query or no match shuffles the liked songs.

## Home-screen widget
`ui/widgets/RecommendationsWidget.kt` (Glance) shows four recommended albums or
playlists; tapping one plays it. It follows the home feed whenever Home loads
and otherwise refreshes once a day.

## App shortcuts
`res/xml/shortcuts.xml`: *Play liked tracks* shuffles the liked songs without
opening the app (`ShortcutPlayActivity`); *Search* opens `outify://search`.

Voice and shortcut entry points can arrive before the app ran: they wait up to
30 s for the Connect runtime (`SpircWrapper.runWhenUsable`) and never crash the
process.

## Testing
- **Browsing without a car**: `AndroidAutoBrowseTest` (`androidTest`) connects
  over the `MediaBrowserCompat` protocol like Android Auto and loads every
  tab with the session down. Needs a device where the debug app is signed out.
- **Android Auto**: Desktop Head Unit (DHU) from the SDK manager. In the Android
  Auto app enable developer mode (tap the version ten times), start the head
  unit server, then `adb forward tcp:5277 tcp:5277` and run `desktop-head-unit`.
  Android Auto only lists apps installed from Play unless *Unknown sources* is
  enabled in its developer settings.
- **Voice**: `adb shell am start -a android.media.action.MEDIA_PLAY_FROM_SEARCH
  -e query "daft punk" -n cc.tomko.outify/.VoicePlayActivity`
- **Shortcuts**: long-press the launcher icon.
