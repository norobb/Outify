//! Friend activity: what followed users listened to. Unofficial presence service,
//! as used by other librespot clients (github.com/crmne/spotifast/issues/799).

use librespot_core::{Error, Session};
use reqwest::{
    Method,
    header::{ACCEPT, HeaderMap, HeaderValue},
};

const BUDDYLIST: &str = "/presence-view/v1/buddylist";

/// The raw buddylist JSON; Kotlin parses it.
pub async fn buddylist(session: &Session) -> Result<String, Error> {
    let mut headers = HeaderMap::new();
    headers.insert(ACCEPT, HeaderValue::from_static("application/json"));
    let body = session
        .spclient()
        .request(&Method::GET, BUDDYLIST, Some(headers), None)
        .await
        .map_err(|e| Error::new(e.kind, format!("cannot load friend activity: {e}")))?;
    String::from_utf8(body.to_vec())
        .map_err(|e| Error::data_loss(format!("unreadable friend activity: {e}")))
}
