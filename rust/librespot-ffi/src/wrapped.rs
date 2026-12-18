//! Spotify Wrapped summary. Endpoint taken from the official app's traffic (2026-12-18).

use librespot_core::{Error, Session};
use reqwest::{
    Method,
    header::{ACCEPT, HeaderMap, HeaderValue},
};

const RETRIEVE: &str = "/campaigns-service/v1/campaigns/wrapped/consumer/retrieve";
// Protobuf field 21 (string) holding "year-in-music", directly followed by field 22 (the share text).
const SHARE_MARKER: &[u8] = b"\xaa\x01\x0dyear-in-music\xb2\x01";

/// The share text of the user's Wrapped summary, e.g. "My year in music. Top artists: …".
pub async fn summary(session: &Session) -> Result<String, Error> {
    let mut headers = HeaderMap::new();
    headers.insert(ACCEPT, HeaderValue::from_static("application/protobuf"));
    let body = session
        .spclient()
        .request(&Method::GET, RETRIEVE, Some(headers), None)
        .await
        .map_err(|e| Error::new(e.kind, format!("cannot load Wrapped: {e}")))?;
    share_text(&body).ok_or_else(|| Error::not_found("no Wrapped summary yet"))
}

fn share_text(body: &[u8]) -> Option<String> {
    let at = body.windows(SHARE_MARKER.len()).position(|w| w == SHARE_MARKER)? + SHARE_MARKER.len();
    let (mut len, mut shift, mut i) = (0usize, 0, at);
    loop {
        let byte = *body.get(i)?;
        len |= ((byte & 0x7f) as usize) << shift;
        i += 1;
        if byte & 0x80 == 0 {
            break;
        }
        shift += 7;
        if shift > 28 {
            return None;
        }
    }
    String::from_utf8(body.get(i..i.checked_add(len)?)?.to_vec()).ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finds_the_share_text_after_its_marker() {
        let text = "My year in music. Top artists: A, B. Minutes listened: 8,579.";
        let mut body = b"\x0a\x03abc".to_vec();
        body.extend_from_slice(SHARE_MARKER);
        body.push(text.len() as u8);
        body.extend_from_slice(text.as_bytes());
        body.extend_from_slice(b"\x30\x01");
        assert_eq!(share_text(&body).as_deref(), Some(text));
    }

    #[test]
    fn missing_or_truncated_text_is_none() {
        assert_eq!(share_text(b"nothing here"), None);
        let mut body = SHARE_MARKER.to_vec();
        body.extend_from_slice(&[50, b'x']);
        assert_eq!(share_text(&body), None);
    }
}
