# Scrobbling (ListenBrainz)

Optional. Outify sends nothing until you enter your own token.

## Connect
1. Copy your user token from <https://listenbrainz.org/settings/>.
2. In Outify: Settings → Misc → Scrobbling → ListenBrainz, paste it and tap Connect.

The same dialog replaces the token or disconnects. Disconnecting removes the token and every listen not sent yet.

## What counts
- Music tracks heard on this phone (librespot, Soloist, downloads). Controlling another device sends nothing, and neither do podcast episodes.
- Half the track or 4 minutes of actual playing time, whichever comes first. Tracks of 30 seconds or less never count.
- Each further round of repeat-one is another listen.
- Only what is played after connecting; older history is not uploaded.

## Offline
Listens that cannot be sent are kept on the phone (up to 5000, then the oldest are dropped) and sent with the next listen or the next app start.

## What is sent
Title, artists, album, length, the Spotify link, the time playback started and the Outify version. The token is stored encrypted and is not part of Android backups or `.outify` exports.

If ListenBrainz also imports your Spotify account, the same play may appear twice.
