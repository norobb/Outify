# Local listening history

Outify keeps its own record of what is played, on the phone, and uses it to
personalise search (and, with later features, the home screen, shuffle and a
recap). Nothing of it is sent anywhere. Separately, and only if you connect it, plays
are sent to your own account: see [SCROBBLING.md](./SCROBBLING.md).

## What is stored
Table `play_history` in the app database (Room, schema 28):
track or episode URI, name, main artist (or show) ID and name, image URL,
duration and the time it was played. A play is recorded once it has been
playing for 30 seconds (`TasteProfile.startRecording`); placeholders without
metadata are skipped.

- The data stays in the app's private database. Like the rest of the app data
  it is part of Android's app backup (`allowBackup`).
- Entries are not deleted yet; `PlayHistoryDao.prune` exists for a later
  retention setting.

## Taste profile
`TasteProfile.artistAffinity()` turns the history into a score per artist:
plays of the last 180 days (`ln(1 + plays) × 2`) plus liked songs
(`ln(1 + count)`). It is cached for 10 minutes.

## Search
`ui/viewmodel/SearchRanker.kt`, used by `SearchViewModel`:
- **Intent**: words like *podcast*, *episode*, *show* put shows and episodes
  first and are left out of their query; *album* and *playlist* work the same
  way for voice search.
- **Ranking** inside a section: text match (exact, prefix, all words; case,
  accents and punctuation ignored) × 1.5, plus the best artist affinity, minus
  0.35 per position in Spotify's order. If two versions of a song exist, the
  one by an artist you play comes first.
- **Section order** follows the best of each section's first three items;
  playlists, episodes and profiles get a small handicap, since they match
  almost any query by name.
- **Top result**: the first item of the leading section, when its text matches.
- **Profiles**: other users, through Pathfinder's `searchUsers`
  (`rust/librespot-ffi/src/spotify/search.rs`).

## "New for you"
`data/repository/DiscoveryRepository.kt`, a shelf above Spotify's home sections:
- **Seeds**: the five most played tracks of the last 60 days, topped up with
  the newest liked songs when there are fewer than three.
- **Sources**: Spotify's radio for the first three seeds, and
  [ReccoBeats](https://reccobeats.com)
  (`GET api.reccobeats.com/v1/track/recommendation`). ReccoBeats receives the
  seed track IDs only: no account, no key, no history.
- **Filter**: anything already played or liked is dropped, at most two tracks
  per artist, 20 in total.
- The artists found also count a little towards the taste profile
  ("adjacent" artists), so search can rank them up.
- Cached per account for six hours; pull to refresh rebuilds it.

## Smart shuffle
Settings → Playback → *Smart shuffle* (on by default), for downloaded music
(`playback/SmartShuffle.kt`, used by `OfflinePlayback` as ExoPlayer's shuffle
order): each artist's tracks are spread evenly over the order, with a random
start and some jitter, and tracks heard in the last three days move back.
Streaming keeps Spotify's own shuffle.

## Recap
Home → *Your recap* (`ui/screens/RecapScreen.kt`): minutes, plays, top five
artists and songs and top three podcasts, for this year, the last 30 days or all
time. *Listening habits* adds different songs and artists, days with music, the
longest run of days, and the most common time of day and weekday (songs only,
in the device's time zone; `data/repository/ListeningHabits.kt`).
It only covers what was played with Outify on this device. Minutes count the
full length of every recorded play, so they can be a little high for skipped
songs.
