# Feature parity with the official Spotify app

As of 2026-12-23. "Feasible" means: with the playback login Outify already has, or
with plain Android APIs, without circumventing Spotify's DRM, without a web-player
`sp_dc` cookie and without patching the librespot submodule. Everything on
Spotify's side that is not the public Web API is unofficial and can break at any
time.

## Already in Outify

| Feature | How |
|---|---|
| Recap (year, last 30 days) | Local play history, [LISTENING_HISTORY.md](./LISTENING_HISTORY.md) |
| Spotify's Wrapped summary | `rust/librespot-ffi/src/wrapped.rs` |
| Lyrics (synced, several sources) | `lyrics/` |
| Blend: create and join | `rust/librespot-ffi/src/blend.rs` |
| Smart shuffle, downloaded music only | `playback/SmartShuffle.kt` |
| Autoplay, radio, "New for you", Jam, sleep timer, podcast video, offline, home feed, crossfade (Soloist) | [README](../README.md) |

## Added with this list

| Feature | How | Source |
|---|---|---|
| Listening habits and all-time recap | Local play history only | `data/repository/ListeningHabits.kt` |
| Friend activity | `GET /presence-view/v1/buddylist` with the playback session. **Unofficial, not yet tried on a device.** Spotify may refuse this token. | [spotifast#799](https://github.com/crmne/spotifast/issues/799), [spotify-buddylist](https://github.com/valeriangalliat/spotify-buddylist) |
| Equalizer | Outify's own presets and bands, or the device's audio effect panel | [AudioEffect](https://developer.android.com/reference/android/media/audiofx/AudioEffect) |

## Missing

| Feature | Verdict | Why |
|---|---|---|
| DJ | Not feasible today | Needs an open, unmerged librespot patch ([librespot#1797](https://github.com/librespot-org/librespot/pull/1797)) |
| Smart shuffle while streaming | Uncertain | The order is decided inside librespot / Spotify; see the comment in `core/spirc/SpircWrapper.kt` |
| daylist, Made for you | Probably there already | Shown if Spotify sends them in the home feed; to be checked on a device |
| Account-wide top artists and songs | Feasible, later | Web API `/me/top`, needs the separate OAuth login ([migration guide](https://developer.spotify.com/documentation/web-api/tutorials/february-2026-migration-guide)) |
| Canvas videos | Unknown | No documented endpoint checked |
| Song credits | Unknown | No documented endpoint checked |
| Concerts, merch | Not looked into | |
| Equalizer for podcast video | Left out | Separate player |

General limits of third-party clients:
[what Spotify allows](https://spotifast.rocks/what-spotify-allows/).
