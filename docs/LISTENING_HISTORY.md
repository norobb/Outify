# Local listening history

Outify keeps its own record of what is played, on the phone, and uses it to
personalise search (and, with later features, the home screen, shuffle and a
recap). Nothing of it is sent anywhere.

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
