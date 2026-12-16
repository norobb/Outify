<!-- markdownlint-disable -->
> [!WARNING]
> Starting from **September 1st 2026** old Spotify credentials will be revoked. Users on version **< 1.8.0** will no longer be able to stream audio.
> To keep streaming audio, update the app and follow [guides](https://github.com/iTomKo/Outify/blob/master/docs/MIGRATING.md).

<div align="center">
  <a href="https://github.com/iTomKo/Outify">
    <img src="./.github/logo.svg" alt="Outify" width="150">
  </a>
  <h1 align="center">
    Outify
  </h1>
  <p>
    <br />
    <strong>
      Implementation of 
      <a href="https://github.com/librespot-org/librespot/">librespot</a>
      for Spotify streaming 
    </strong>
  </p>

  <p>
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
  [![GitHub Issues or Pull Requests](https://img.shields.io/github/issues/iTomKo/Outify?style=for-the-badge)](https://github.com/iTomKo/Outify/issues)
  [![Weblate project translated](https://img.shields.io/weblate/progress/outify?server=https%3A%2F%2Ftranslate.codeberg.org&style=for-the-badge)](https://translate.codeberg.org/engage/outify/)
</div>

### Information
Third party open source Android Spotify client with Material 3 using librespot Rust

> [!WARNING]
> Outify is still in early development.
> Any contributions are welcomed.

> [!NOTE]
> Outify requires premium Spotify account!
> No support will be provided for non-premium users.

### Features
Outify is based on librespot backend allowing us to stream Spotify audio.

- Searching Spotify, ranked by your listening taste, with a top result, podcast-aware queries and user profiles, see [LISTENING_HISTORY.md](https://github.com/iTomKo/Outify/blob/master/docs/LISTENING_HISTORY.md)
- Streaming S16 audio
- Playback through Spotify Soloist (Spotify's official player) for accounts that librespot can no longer stream, in up to lossless quality, see [SOLOIST.md](https://github.com/iTomKo/Outify/blob/master/docs/SOLOIST.md)
- Offline listening: download playlists, albums and liked songs (AAC or lossless FLAC) and play them without a connection, see [OFFLINE.md](https://github.com/iTomKo/Outify/blob/master/docs/OFFLINE.md)
- Viewing playlists, albums, artists, your library
- Android Auto, voice play through Google Assistant / Gemini, a home-screen widget and app shortcuts, see [ANDROID_AUTO.md](https://github.com/iTomKo/Outify/blob/master/docs/ANDROID_AUTO.md)
- "New for you" on the home screen, built from what you play
- Autoplay: when a song, album or playlist ends, similar music keeps playing
- Smart shuffle for downloaded music: songs by the same artist are spread out, recently heard ones come later
- Your recap: listening time, top artists, songs and podcasts for this year or the last 30 days
- Sleek Material 3 design
- Dynamic Material Theme

### Contributing
Please take a look at [CONTRIBUTING.md](https://github.com/iTomKo/Outify/blob/master/docs/CONTRIBUTING.md)

### Help & Support
Contact us through Github:
- via [issues](https://github.com/iTomKo/Outify/issues) for reports, feature requests, bug reports, ..
- via [discussions](https://github.com/iTomKo/Outify/discussions) for help with the application.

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
- [x] offline support (downloads recorded through Soloist, see [OFFLINE.md](https://github.com/iTomKo/Outify/blob/master/docs/OFFLINE.md))
    - [x] playlists, albums and liked songs
    - [x] lossless downloads (FLAC, up to 24 bit)
    - [x] downloaded playlists in the library while offline
    - [ ] podcast episodes
- [x] lossless streaming (through Soloist)
- [x] media notification
- [x] keep alive lifecycle
- [x] Android Auto and voice play

### Screenshots
<p>
    <img src="docs/images/playerscreen.png" alt="Player interface" width="200" hspace="10"/>
    <img src="docs/images/lyrics.png" alt="Player interface" width="200" hspace="10"/>
    <img src="docs/images/artist.png" alt="Artist view" width="200" hspace="10"/>
    <img src="docs/images/liked.png" alt="Liked view" width="200" hspace="10"/>
</p>

[View entire gallery](./docs/images/)

### Translation
We use Weblate to translate *Outify*. For more details or to submit translations, visit our [Weblate page](https://translate.codeberg.org/engage/outify/).
[![Translation status](https://translate.codeberg.org/widget/outify/multi-auto.svg)](https://translate.codeberg.org/engage/outify/)

### Attribution
[librespot-org/librespot](https://github.com/librespot-org/librespot) for providing the required backend

[PixelPlay](https://github.com/theovilardo/PixelPlayer/) for UI, UX inspiration

[OuterTune](https://github/OuterTune/OuterTune) for UI, UX inspiration

[lrc.red](https://lrc.red) for time synced lyrics

[ReccoBeats](https://reccobeats.com) for track recommendations

Google for Jetpack Compose, Material Components and Icons

### Disclaimer
Outify is not affiliated with Spotify, Google or librespot in any way. Usage of this app **can** be against Spotify ToS.
Use at your own risk.

Made with ❤️ by TomKo

