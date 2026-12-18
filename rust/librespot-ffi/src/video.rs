//! Video of podcast episodes. Endpoints and the `source id` location were taken from the official app's
//! traffic (2026-12-18): `spotify.metadata.Episode` field 53 holds `0x02 + 16-byte video source id`.

use std::io::Read;

use librespot_core::{Error, Session, SpotifyUri};
use reqwest::{
    Method,
    header::{ACCEPT, HeaderMap, HeaderValue},
};

const MANIFEST: &str = "/manifests/v10/json/sources";
const MANIFEST_OPTIONS: &str = "gzip+no_h264_high+supports_drm";
const SOURCE_FIELD: u64 = 53;
const VIDEO_SOURCE: u8 = 2;

/// The manifest JSON of an episode's video, or `None` when the episode has no video.
pub async fn manifest(session: &Session, episode_uri: &str) -> Result<Option<String>, Error> {
    let uri = SpotifyUri::from_uri(episode_uri)?;
    if !matches!(uri, SpotifyUri::Episode { .. }) {
        return Err(Error::invalid_argument("not an episode URI"));
    }
    let episode = session.spclient().get_episode_metadata(&uri).await?;
    let Some(source) = source_id(&episode) else {
        return Ok(None);
    };
    let mut headers = HeaderMap::new();
    headers.insert(ACCEPT, HeaderValue::from_static("application/json"));
    let endpoint = format!("{MANIFEST}/{source}/options/{MANIFEST_OPTIONS}");
    let body = session
        .spclient()
        .request(&Method::GET, &endpoint, Some(headers), None)
        .await
        .map_err(|e| Error::new(e.kind, format!("cannot load the episode video: {e}")))?;
    text(&body).map(Some)
}

/// The manifest arrives gzip-compressed (the `gzip` option in its path); plain text is accepted too.
fn text(body: &[u8]) -> Result<String, Error> {
    let mut out = String::new();
    if body.starts_with(&[0x1f, 0x8b]) {
        flate2::read::GzDecoder::new(body)
            .read_to_string(&mut out)
            .map_err(|e| Error::data_loss(format!("cannot unpack the video manifest: {e}")))?;
        return Ok(out);
    }
    String::from_utf8(body.to_vec()).map_err(|_| Error::data_loss("the video manifest is not text"))
}

/// Hex of the video source id in a serialized `Episode`, if it has one.
fn source_id(message: &[u8]) -> Option<String> {
    let mut at = 0;
    while at < message.len() {
        let (tag, next) = varint(message, at)?;
        at = next;
        match tag & 7 {
            0 => at = varint(message, at)?.1,
            1 => at += 8,
            5 => at += 4,
            2 => {
                let (len, start) = varint(message, at)?;
                let end = start.checked_add(len as usize)?;
                let value = message.get(start..end)?;
                if tag >> 3 == SOURCE_FIELD && value.len() == 17 && value[0] == VIDEO_SOURCE {
                    return Some(value[1..].iter().map(|b| format!("{b:02x}")).collect());
                }
                at = end;
            }
            _ => return None,
        }
    }
    None
}

fn varint(buf: &[u8], mut at: usize) -> Option<(u64, usize)> {
    let (mut value, mut shift) = (0u64, 0);
    loop {
        let byte = *buf.get(at)?;
        at += 1;
        value |= ((byte & 0x7f) as u64) << shift;
        if byte & 0x80 == 0 {
            return Some((value, at));
        }
        shift += 7;
        if shift > 63 {
            return None;
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn field_53(value: &[u8]) -> Vec<u8> {
        let mut out = vec![0xaa, 0x03, value.len() as u8];
        out.extend_from_slice(value);
        out
    }

    #[test]
    fn reads_the_video_source_and_skips_the_other_kind() {
        let mut other = vec![1u8];
        other.extend_from_slice(&[0xaa; 16]);
        let mut video = vec![2u8];
        video.extend_from_slice(&[0x11; 16]);
        let mut message = vec![0x08, 0x96, 0x01, 0x12, 0x03, b'a', b'b', b'c']; // other fields first
        message.extend(field_53(&other));
        message.extend(field_53(&video));
        assert_eq!(source_id(&message).as_deref(), Some("11111111111111111111111111111111"));
    }

    #[test]
    fn manifest_text_is_unpacked_when_gzipped() {
        use std::io::Write;
        let mut enc = flate2::write::GzEncoder::new(Vec::new(), flate2::Compression::default());
        enc.write_all(br#"{"contents":[]}"#).unwrap();
        assert_eq!(text(&enc.finish().unwrap()).unwrap(), r#"{"contents":[]}"#);
        assert_eq!(text(b"{}").unwrap(), "{}");
        assert!(text(&[0xff, 0xfe, 0x00]).is_err());
    }

    #[test]
    fn an_episode_without_video_has_no_source() {
        assert_eq!(source_id(&[0x08, 0x01, 0x12, 0x01, b'x']), None);
        assert_eq!(source_id(&[0x12, 0x09, b'x']), None); // truncated
    }
}
