//! Find duplicate and no longer available songs in a playlist.
use crate::{metadata::batch, playlist_api};
use librespot_core::{Error, Session, SpotifyUri, date::Date};
use librespot_metadata::{Track, restriction::Restrictions};
use librespot_protocol::{extension_kind::ExtensionKind, playlist4_external::Item};
use protobuf::Message;
use serde::{Deserialize, Serialize};
use std::collections::{HashMap, HashSet};

#[derive(Serialize)]
pub struct Scan {
    /// Hex playlist revision the positions belong to.
    revision: String,
    /// Every entry at that revision, so a later undo can tell whether the playlist changed.
    uris: Vec<String>,
    items: Vec<Finding>,
}

#[derive(Debug, PartialEq, Serialize)]
struct Finding {
    index: usize,
    uri: String,
    name: String,
    artist: String,
    reason: Reason,
    /// The whole protobuf entry (hex), so undo can send its date added and added-by back.
    item: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
#[serde(rename_all = "lowercase")]
enum Reason {
    Duplicate,
    Unavailable,
}

struct Listener {
    country: String,
    catalogue: String,
}

pub async fn scan(session: &Session, id: &str) -> Result<Scan, Error> {
    let data = session.user_data();
    let listener = Listener {
        country: data.country,
        catalogue: data
            .attributes
            .get("catalogue")
            .map_or("premium", String::as_str)
            .to_owned(),
    };
    // Every allow-list would reject an unknown country.
    if listener.country.is_empty() {
        return Err(Error::unavailable("account country is not known yet"));
    }

    let content = playlist_api::read(session, id).await?;
    let uris: Vec<String> = content
        .contents
        .items
        .iter()
        .map(|item| item.uri().to_owned())
        .collect();

    let mut seen = HashSet::new();
    let wanted: Vec<_> = uris
        .iter()
        .filter(|uri| is_track(uri) && seen.insert(uri.as_str()))
        .collect();
    let mut tracks = batch::entities(
        session,
        &wanted,
        ExtensionKind::TRACK_V4,
        batch::decode_full_track,
    )
    .await?;

    let alternatives: Vec<String> = tracks
        .values()
        .filter(|track| !listener.can_play(track))
        .flat_map(|track| track.alternatives.iter().map(SpotifyUri::to_uri))
        .filter(|uri| !seen.contains(uri.as_str()))
        .collect::<HashSet<_>>()
        .into_iter()
        .collect();
    let alternatives = batch::entities(
        session,
        &alternatives.iter().collect::<Vec<_>>(),
        ExtensionKind::TRACK_V4,
        batch::decode_full_track,
    )
    .await?;
    tracks.extend(alternatives);

    let mut items = findings(&uris, &tracks, &listener);

    // Tracks already have their names; episodes are only looked up if they are listed.
    let episodes: HashSet<&String> = items
        .iter()
        .filter(|item| !is_track(&item.uri))
        .map(|item| &item.uri)
        .collect();
    let episodes = batch::entities(
        session,
        &episodes.into_iter().collect::<Vec<_>>(),
        ExtensionKind::EPISODE_V4,
        batch::decode_episode_title,
    )
    .await?;
    for item in &mut items {
        if let Some((name, show)) = episodes.get(&item.uri) {
            item.name.clone_from(name);
            item.artist.clone_from(show);
        }
    }

    for finding in &mut items {
        finding.item = hex(&content.contents.items[finding.index].write_to_bytes()?);
    }

    Ok(Scan {
        revision: hex(content.revision()),
        uris,
        items,
    })
}

pub async fn remove(
    session: &Session,
    id: &str,
    revision: &str,
    indices: &[usize],
) -> Result<(), Error> {
    playlist_api::remove_at(session, id, &unhex(revision)?, indices).await
}

/// What Kotlin saved before removing: the scan cut down to the removed entries.
#[derive(Deserialize)]
struct Backup {
    uris: Vec<String>,
    items: Vec<Saved>,
}

#[derive(Deserialize)]
struct Saved {
    index: usize,
    item: String,
}

/// Put the entries of a backup back where they were.
pub async fn restore(session: &Session, id: &str, backup: &str) -> Result<(), Error> {
    let (before, removed) = parse_backup(backup)?;
    playlist_api::restore_at(session, id, &before, removed).await
}

fn parse_backup(backup: &str) -> Result<(Vec<String>, Vec<(usize, Item)>), Error> {
    let backup: Backup = serde_json::from_str(backup)?;
    let removed = backup
        .items
        .iter()
        .map(|saved| Ok((saved.index, Item::parse_from_bytes(&unhex(&saved.item)?)?)))
        .collect::<Result<_, Error>>()?;
    Ok((backup.uris, removed))
}

fn is_track(uri: &str) -> bool {
    matches!(SpotifyUri::from_uri(uri), Ok(SpotifyUri::Track { .. }))
}

fn is_episode(uri: &str) -> bool {
    matches!(SpotifyUri::from_uri(uri), Ok(SpotifyUri::Episode { .. }))
}

/// The first occurrence of a URI stays; every occurrence of an unavailable track is listed.
/// Local files and anything else are left alone.
fn findings(uris: &[String], tracks: &HashMap<String, Track>, listener: &Listener) -> Vec<Finding> {
    let mut seen = HashSet::new();
    uris.iter()
        .enumerate()
        .filter_map(|(index, uri)| {
            let track = is_track(uri);
            if !track && !is_episode(uri) {
                return None;
            }
            let repeated = !seen.insert(uri);
            let reason = if track && listener.is_gone(uri, tracks) {
                Reason::Unavailable
            } else if repeated {
                Reason::Duplicate
            } else {
                return None;
            };
            let metadata = tracks.get(uri);
            Some(Finding {
                index,
                uri: uri.clone(),
                name: metadata.map(|it| it.name.clone()).unwrap_or_default(),
                artist: metadata
                    .map(|it| {
                        it.artists
                            .iter()
                            .map(|artist| artist.name.as_str())
                            .collect::<Vec<_>>()
                            .join(", ")
                    })
                    .unwrap_or_default(),
                reason,
                item: String::new(),
            })
        })
        .collect()
}

impl Listener {
    /// The player's restriction rule (librespot `allowed_for_user`, which is private).
    fn is_allowed(&self, restrictions: &Restrictions) -> bool {
        let listed = |countries: &[String]| countries.contains(&self.country);
        for restriction in restrictions
            .iter()
            .filter(|it| it.catalogue_strs.contains(&self.catalogue))
        {
            if let Some(allowed) = &restriction.countries_allowed {
                return listed(allowed);
            }
            if let Some(forbidden) = &restriction.countries_forbidden {
                return !listed(forbidden);
            }
        }
        true
    }

    fn can_play(&self, track: &Track) -> bool {
        !track.files.is_empty() && self.is_allowed(&track.restrictions)
    }

    /// `tracks` lacks exactly those Spotify answered with 404/410.
    fn is_gone(&self, uri: &str, tracks: &HashMap<String, Track>) -> bool {
        let Some(track) = tracks.get(uri) else {
            return true;
        };
        // Not released yet is not "no longer available".
        let now = Date::now_utc();
        let embargoed = now < track.earliest_live_timestamp
            || (!track.availability.is_empty()
                && track.availability.iter().all(|it| now < it.start));
        !embargoed
            && !self.can_play(track)
            && !track.alternatives.iter().any(|alternative| {
                tracks
                    .get(&alternative.to_uri())
                    .is_some_and(|it| self.can_play(it))
            })
    }
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

fn unhex(text: &str) -> Result<Vec<u8>, Error> {
    let invalid = || Error::invalid_argument("invalid hex value");
    if text.is_empty() || text.len() % 2 != 0 || !text.bytes().all(|it| it.is_ascii_hexdigit()) {
        return Err(invalid());
    }
    (0..text.len())
        .step_by(2)
        .map(|at| u8::from_str_radix(&text[at..at + 2], 16).map_err(|_| invalid()))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use librespot_core::SpotifyId;
    use librespot_protocol::metadata::{
        Album, AudioFile, Availability as AvailabilityMessage, Restriction as RestrictionMessage,
        Track as TrackMessage, restriction::Country_restriction as Country,
    };

    fn uri(kind: &str, value: u8) -> String {
        format!(
            "spotify:{kind}:{}",
            SpotifyId::from_raw(&[value; 16]).unwrap().to_base62()
        )
    }

    fn message(value: u8) -> TrackMessage {
        TrackMessage {
            gid: Some(vec![value; 16]),
            name: Some(format!("Track {value}")),
            album: Some(Album {
                gid: Some(vec![value; 16]),
                date: Some(Default::default()).into(),
                ..Default::default()
            })
            .into(),
            file: vec![AudioFile {
                file_id: Some(vec![value; 20]),
                format: Some(Default::default()),
                ..Default::default()
            }],
            ..Default::default()
        }
    }

    fn restricted(value: u8, allowed: Option<&str>, forbidden: Option<&str>) -> TrackMessage {
        let mut track = message(value);
        track.restriction.push(RestrictionMessage {
            catalogue_str: vec!["premium".into()],
            country_restriction: allowed
                .map(|it| Country::CountriesAllowed(it.into()))
                .or(forbidden.map(|it| Country::CountriesForbidden(it.into()))),
            ..Default::default()
        });
        track
    }

    fn scan_of(uris: &[String], messages: &[TrackMessage]) -> Vec<(usize, Reason)> {
        let tracks = messages
            .iter()
            .map(|message| {
                let track = Track::try_from(message).unwrap();
                (track.id.to_uri(), track)
            })
            .collect();
        let listener = Listener {
            country: "DE".into(),
            catalogue: "premium".into(),
        };
        findings(uris, &tracks, &listener)
            .into_iter()
            .map(|it| (it.index, it.reason))
            .collect()
    }

    #[test]
    fn the_first_copy_stays_and_local_files_are_never_listed() {
        let local = "spotify:local:a:b:c:1".to_owned();
        let uris = [
            uri("track", 1),
            local.clone(),
            uri("episode", 2),
            uri("track", 1),
            local,
            uri("episode", 2),
        ];
        assert_eq!(
            scan_of(&uris, &[message(1)]),
            [(3, Reason::Duplicate), (5, Reason::Duplicate)]
        );
    }

    #[test]
    fn restrictions_missing_files_and_deleted_tracks_are_unavailable() {
        let mut no_files = message(5);
        no_files.file.clear();
        let messages = [
            restricted(1, Some("DEFR"), None),
            restricted(2, Some("US"), None),
            restricted(3, None, Some("DE")),
            restricted(4, None, Some("US")),
            no_files,
        ];
        // Track 6 is unknown to Spotify (404); both of its copies are listed.
        let uris: Vec<_> = [1, 2, 3, 4, 5, 6, 6].map(|it| uri("track", it)).into();
        assert_eq!(
            scan_of(&uris, &messages),
            [1, 2, 4, 5, 6].map(|index| (index, Reason::Unavailable))
        );
    }

    #[test]
    fn a_playable_alternative_or_a_future_release_keeps_the_track() {
        let mut relinked = restricted(1, Some(""), None);
        relinked.alternative.push(TrackMessage {
            gid: Some(vec![2; 16]),
            ..Default::default()
        });
        let uris = [uri("track", 1)];
        assert!(scan_of(&uris, &[relinked.clone(), message(2)]).is_empty());
        for alternative in [restricted(2, Some("US"), None), message(3)] {
            assert_eq!(
                scan_of(&uris, &[relinked.clone(), alternative]),
                [(0, Reason::Unavailable)]
            );
        }

        let mut unreleased = message(1);
        unreleased.file.clear();
        unreleased.earliest_live_timestamp = Some(4_000_000_000_000);
        assert!(scan_of(&uris, &[unreleased]).is_empty());

        let mut announced = restricted(1, Some("US"), None);
        announced.availability.push(AvailabilityMessage {
            start: Some(librespot_protocol::metadata::Date {
                year: Some(2100),
                month: Some(1),
                day: Some(1),
                ..Default::default()
            })
            .into(),
            ..Default::default()
        });
        assert!(scan_of(&uris, &[announced]).is_empty());
    }

    #[test]
    fn a_backup_gives_back_the_whole_entry() {
        let mut item = Item::new();
        item.set_uri(uri("track", 1));
        item.attributes.mut_or_insert_default().set_timestamp(42);
        let json = serde_json::json!({
            "revision": "00",
            "uris": [item.uri()],
            "items": [{"index": 0, "name": "x", "item": hex(&item.write_to_bytes().unwrap())}],
        });
        let (before, removed) = parse_backup(&json.to_string()).unwrap();
        assert_eq!(before, [item.uri()]);
        assert_eq!(removed, [(0, item)]);
        assert!(parse_backup("{}").is_err());
        assert!(parse_backup(r#"{"uris":[],"items":[{"index":0,"item":"zz"}]}"#).is_err());
    }

    #[test]
    fn revisions_survive_the_round_trip_to_the_app() {
        assert_eq!(
            unhex(&hex(&[0, 1, 0xab, 0xff])).unwrap(),
            [0, 1, 0xab, 0xff]
        );
        for bad in ["", "a", "zz", "+1", "ää"] {
            assert!(unhex(bad).is_err());
        }
    }
}
