<!-- markdownlint-disable -->
> [!NOTE]
> This is **norobb's fork** of [iTomKo/Outify](https://github.com/iTomKo/Outify). It adds Android Auto, Spotify Soloist playback, offline listening and more on top of upstream.
> Fork builds are on the [releases page](https://github.com/norobb/Outify/releases). They are signed with a different key than the official builds, so uninstall an official build before installing one.

> [!WARNING]
> Since **September 1st 2026** old Spotify credentials are revoked. Versions **< 1.8.0** can no longer stream audio.
> Update the app and follow the [migration guide](./docs/MIGRATING.md).

<div align="center">
  <a href="https://github.com/norobb/Outify">
    <img src="./.github/logo.svg" alt="Outify" width="150">
  </a>
  <h1 align="center">
    Outify
  </h1>
  <p>
    <br />
    <strong>
      Android Spotify client built on
      <a href="https://github.com/librespot-org/librespot/">librespot</a>
    </strong>
  </p>

  <p>
    <a href="https://github.com/norobb/Outify/releases">Download</a>
    ·
    <a href="https://github.com/iTomKo/Outify/issues/new?assignees=&labels=bug&projects=&template=bug_report.yml">Report Bug</a>
    ·
    <a href="https://github.com/iTomKo/Outify/issues/new?template=feature_request.md">Request Feature</a>
    ·
    <a href="https://github.com/iTomKo/Outify/discussions/new?category=q-a">Ask Question</a>
  </p>

  <br />

  ![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?&style=for-the-badge&logo=kotlin&logoColor=white)
  ![Android](https://img.shields.io/badge/Android-34A853?style=for-the-badge&logo=android&logoColor=white)
  ![Rust](https://img.shields.io/badge/Rust-000000?style=for-the-badge&logo=rust&logoColor=white)

  [![GitHub License](https://img.shields.io/github/license/iTomKo/Outify?style=for-the-badge&label=%20)](https://www.gnu.org/licenses/gpl-3.0)
  [![GitHub Release](https://img.shields.io/github/v/release/norobb/Outify?style=for-the-badge)](https://github.com/norobb/Outify/releases)
</div>

### Information
Third-party, open-source Android Spotify client with Material 3, using librespot (Rust) for playback.

> [!WARNING]
> Outify is still in early development.
> Contributions are welcome.

> [!NOTE]
> Outify requires a Spotify Premium account.
> No support is provided for free accounts.

### Features
**Listening**
- Streaming through librespot, or through Spotify Soloist (Spotify's official player) for accounts that librespot can no longer stream, with quality up to lossless, see [SOLOIST.md](./docs/SOLOIST.md)
- Autoplay: after a single song, album or playlist, similar music keeps playing
- Smart shuffle for downloaded music: spreads out songs by the same artist and plays recently heard songs later
- Equalizer with presets and per-band sliders for music from librespot, Soloist and downloads
- Offline listening (alpha): download playlists, albums and liked songs in AAC or lossless FLAC, see [OFFLINE.md](./docs/OFFLINE.md)
    - downloads run in the background and are never shown as playback; your own music keeps playing
    - offline, the library shows what is downloaded, and your name and profile picture stay
- Alarm (Settings → Alarm): wake up to a playlist or your liked songs, with slowly rising volume, on the weekdays you choose, with snooze
- Sleep timer: after a set time, or at the end of the song or episode
- Optional scrobbling to ListenBrainz with your own token, see [SCROBBLING.md](./docs/SCROBBLING.md)
- Share up to five lyrics lines as an image card with the cover and its colours
- Jams, queue, radio and synced lyrics; join a Jam from its sheet by pasting the link or photographing the QR code
- Friend activity: what the people you follow listened to (unofficial Spotify service)

**Finding music**
- Search ranked by your listening taste: the version of a song closest to what you usually play comes first, and podcast searches show shows and episodes first
- Search for other users' profiles
- "New for you" on the home screen, based on what you listen to
- Your recap: minutes, plays, top artists, songs, podcasts and listening habits for the year, the last 30 days or all time, plus what you played last and when

**Everywhere**
- Android Auto: home, recently played, liked songs, playlists, albums, artists, recommendations and search
- Gemini and Google Assistant: "Play … on Outify"
- Home-screen widget with recommendations, and app shortcuts
- Sleek Material 3 design with dynamic theme

What the official app has and Outify does not: [FEATURE_PARITY.md](./docs/FEATURE_PARITY.md)

### Contributing
Please take a look at [CONTRIBUTING.md](./docs/CONTRIBUTING.md)

### Help & Support
Contact upstream through GitHub:
- [issues](https://github.com/iTomKo/Outify/issues) for bug reports and feature requests
- [discussions](https://github.com/iTomKo/Outify/discussions) for help with the application

Problems that only happen in this fork's builds (Soloist, offline, Android Auto, …) go to [this fork's issues](https://github.com/norobb/Outify/issues).

### Roadmap
- [x] raw PCM streaming
- [x] adding to queue
- [x] starting radio
- [x] playlist support
    - [x] playing and viewing playlist
    - [x] modifying playlist
- [x] interacting with spotify account
    - [x] login to Spotify Web API
- [x] jams
    - [x] starting, ending and inviting
    - [x] joining jams
        - joining is supported, although is still buggy and acts unexpectedly
- [x] offline support
    - [x] downloading playlists, albums and liked songs (through Soloist)
    - [x] lossless downloads (FLAC, up to 24 bit)
    - [x] downloaded playlists in the library while offline
    - [ ] podcast episodes
- [x] lossless streaming (through Soloist)
- [x] media notification
- [x] keep alive lifecycle
- [x] Android Auto, voice control and home-screen widget
- [x] autoplay and smart shuffle
- [x] personalised search, recommendations and recap

### Screenshots
<p>
    <img src="docs/images/playerscreen.png" alt="Player" width="200" hspace="10"/>
    <img src="docs/images/lyrics.png" alt="Lyrics" width="200" hspace="10"/>
    <img src="docs/images/artist.png" alt="Artist view" width="200" hspace="10"/>
    <img src="docs/images/liked.png" alt="Liked songs" width="200" hspace="10"/>
</p>

[View entire gallery](./docs/images/)

### Language
Translations come from upstream (Weblate): [translate.codeberg.org/engage/outify](https://translate.codeberg.org/engage/outify/). This fork adds German strings for its own features.

### Attribution
[librespot-org/librespot](https://github.com/librespot-org/librespot) for providing the required backend

[PixelPlay](https://github.com/theovilardo/PixelPlayer/) for UI, UX inspiration

[OuterTune](https://github.com/OuterTune/OuterTune) for UI, UX inspiration

[lrc.red](https://lrc.red) for time synced lyrics

[ReccoBeats](https://reccobeats.com) for track recommendations

Google for Jetpack Compose, Material Components and Icons

### Disclaimer
Outify is not affiliated with Spotify, Google or librespot in any way. Usage of this app **can** be against Spotify ToS.
Use at your own risk.

Made with ❤️ by TomKo<br>
Edited by norobb
