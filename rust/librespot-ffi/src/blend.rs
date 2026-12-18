//! Spotify Blend invitations. Endpoints taken from open.spotify.com web-player traffic (2026-12-18).

use librespot_core::{Error, Session};
use reqwest::{
    Method,
    header::{ACCEPT, CONTENT_LENGTH, HeaderMap, HeaderValue},
};
use serde::Deserialize;

const GENERATE: &str = "/blend-invitation/v1/generate?market=from_token";
const JOIN: &str = "/blend-invitation/v2/join";

#[derive(Deserialize)]
struct Generated {
    invite: String,
}

#[derive(Deserialize)]
struct Joined {
    playlist_uri: String,
}

fn headers() -> HeaderMap {
    let mut headers = HeaderMap::new();
    headers.insert(ACCEPT, HeaderValue::from_static("application/json"));
    headers.insert(CONTENT_LENGTH, HeaderValue::from_static("0"));
    headers
}

/// Creates a Blend invitation and returns its share link.
pub async fn invite(session: &Session) -> Result<String, Error> {
    let body = session
        .spclient()
        .request(&Method::POST, GENERATE, Some(headers()), None)
        .await
        .map_err(|e| Error::new(e.kind, format!("cannot create a Blend invitation: {e}")))?;
    let generated: Generated = serde_json::from_slice(&body)
        .map_err(|e| Error::data_loss(format!("unreadable Blend invitation: {e}")))?;
    Ok(generated.invite)
}

/// Joins the Blend behind an invitation token and returns the Blend's playlist URI.
pub async fn join(session: &Session, token: &str) -> Result<String, Error> {
    if !is_token(token) {
        return Err(Error::invalid_argument("invalid Blend invitation token"));
    }
    let endpoint = format!("{JOIN}/{token}?market=from_token");
    let body = session
        .spclient()
        .request(&Method::PUT, &endpoint, Some(headers()), None)
        .await
        .map_err(|e| Error::new(e.kind, format!("cannot join the Blend: {e}")))?;
    let joined: Joined = serde_json::from_slice(&body)
        .map_err(|e| Error::data_loss(format!("unreadable Blend join response: {e}")))?;
    Ok(joined.playlist_uri)
}

/// Tokens are short alphanumeric ids; this keeps them safe to put in a URL path.
pub fn is_token(token: &str) -> bool {
    !token.is_empty() && token.len() <= 64 && token.chars().all(|c| c.is_ascii_alphanumeric())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tokens_are_alphanumeric_path_safe_ids() {
        assert!(is_token("0123456789abcdef"));
        assert!(!is_token(""));
        assert!(!is_token("../x"));
        assert!(!is_token("a?b=c"));
    }

    #[test]
    fn spotify_responses_decode() {
        let g: Generated = serde_json::from_str(
            r#"{"invite":"https://open.spotify.com/blend/taste-match/0123456789abcdef?si=x"}"#,
        )
        .unwrap();
        assert!(g.invite.contains("taste-match/0123456789abcdef"));
        let j: Joined =
            serde_json::from_str(r#"{"playlist_uri":"spotify:playlist:37i9dQZF1EXAMPLEEXAMPLE"}"#)
                .unwrap();
        assert_eq!(j.playlist_uri, "spotify:playlist:37i9dQZF1EXAMPLEEXAMPLE");
    }
}
