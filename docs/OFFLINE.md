# Offline listening

Playlists, albums and the liked songs can be kept on the phone and played
without a connection.

## Using it
- The download button sits in the header of a playlist, an album and the liked
  songs. It shows progress while the songs come in and a check mark when all
  are there; tapping it again removes the download.
- Downloaded songs carry a small mark in track lists. Without a connection,
  songs that are not downloaded are dimmed.
- Settings → Downloads lists everything that is downloaded (play, remove), the
  queue with the songs in progress, the storage used, and the settings:
  Wi-Fi only (default on), quality, simultaneous downloads (Soloist only) and
  "Play downloads when online".
- Without a connection the library shows what is downloaded ("Available
  offline") at the top of the playlists, and a downloaded playlist opens from
  what was stored with the download (name, songs, metadata, covers).
- Without a connection, playing a playlist, album or the liked songs plays its
  downloaded songs; the player, notification, widget and queue work as usual.
  With "Play downloads when online", downloaded collections always play from
  the phone.

## How the songs are fetched
Downloads need Spotify Soloist (see [SOLOIST.md](SOLOIST.md)). For each song a
second Soloist runs in single-track mode (`-s <uri>`) with its own data dir (a
copy of the main instance's signed-in session, its API key set up for that
dir) and its own PCM FIFO. It plays the song through Spotify's own stack and
exits at its end; the app encodes the PCM as it arrives. Nothing is decrypted
by Outify. Soloist plays at about the speed of the music, so one song takes
roughly its own length; up to eight run side by side (default two). Spotify
sees these as plays of the account.

The recording Soloists keep the main instance's device ID (Spotify binds the
stored session to it) but never reach Spotify's dealer (`SQ_BLOCK_HOSTS=dealer`,
handled in `soloist/guard/src/lib.rs`). Without a dealer connection a Soloist
does not register with Spotify Connect: a download is not shown as playback on
the account's devices (no media notification, nothing in the Spotify app) and
never takes the active device, so your own music keeps playing on the phone
while the queue runs.

## Quality
Settings → Downloads → Quality:
- **Normal**: AAC 160 kbps from Spotify's 160 kbps stream (about 1.2 MB a minute).
- **High** (default): AAC 256 kbps from Spotify's 320 kbps stream (about 2 MB a minute).
- **Lossless**: FLAC from Spotify's lossless stream (Soloist level 6, up to
  24 bit), with volume normalization off so Soloist hands over the samples
  unchanged. `LosslessSink` turns them back into the exact integers and finds
  the bit depth from the music (16 bit while every sample fits, else 24);
  `FlacFileEncoder` is a small FLAC encoder of our own, since Android has none
  that keeps 24 bit on every version. About 5 to 10 MB a minute.

A new quality applies to songs downloaded from then on.

## Storage
- `files/offline/tracks/<track id>.m4a|.flac`: the songs, in the app's private
  storage only (not visible to other apps, not backed up).
- `files/offline/covers/<image id>`: album covers; Coil serves Spotify cover
  URLs from here (`OfflineCoverInterceptor`), so artwork shows offline.
- `databases/offline.db`: collections, their tracks (with full metadata) and
  the download state. Kept apart from the library database, so a library
  resync or logout does not drop downloads.
- `files/soloist-dl/<slot>/`: the recording Soloists' data and cache.

Songs are fetched in the order of their collections, the first songs of every
downloaded playlist first, so each becomes playable early. The recording
Soloists' stream caches are deleted after each run.

A song stays as long as any downloaded collection holds it. Each download run
first resolves every collection again: new songs in a playlist are queued,
removed ones are deleted.

## Code
`app/src/main/java/cc/tomko/outify/offline/`:
- `OfflineManager`: collections, queue, settings, network state.
- `OfflineDownloadService`: foreground service (`dataSync`) running the queue.
- `SoloistTrackDownloader`; `PcmSink` with `AacFileEncoder` and `LosslessSink` + `FlacFileEncoder`.
- `OfflinePlayback`: ExoPlayer for downloaded songs; owns
  `PlaybackStateHolder` as `PlaybackOwner.OFFLINE` while it plays.
  `SpircWrapper` routes play requests and controls to it.

## Limits
- Android 15+ allows a data sync service 6 hours a day, and Android 12+ does
  not let it start from the background. A queue that stopped (time used up,
  network gone while the app was closed) continues when the app is opened
  again, when the network comes back while it is open, or with Resume under
  Settings → Downloads.
- A song that Spotify interrupts (for example for another stream of the
  account) is tried again in the next run without counting as a failure.
- Podcast episodes are not downloaded yet.
- Downloads need the network that the setting allows (Wi-Fi by default).
