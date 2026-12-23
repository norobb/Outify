use crate::spotify::client::SpotifyClient;
use reqwest::Url;
use scraper::{Html, Selector};

const SHORTLINKS: [&str; 2] = ["spotify.link", "spotify.app.link"];
const LINK: &str = "open.spotify.com";

impl SpotifyClient {
    /// Follows a short link to its open.spotify.com address; null when it leads elsewhere.
    pub async fn resolve_short_link(&self, url: &str) -> Option<String> {
        let parsed = Url::parse(url).ok()?;
        if !SHORTLINKS.contains(&parsed.host_str()?) {
            return None;
        }
        let response = self.client.get(parsed).send().await.ok()?;
        // Either redirected there, or a page that names its address.
        let redirected = response.url().clone();
        let resolved = if redirected.host_str() == Some(LINK) {
            redirected
        } else {
            address_in_page(&response.text().await.ok()?)?
        };
        Some(resolved.into())
    }
}

/// The preview tag, or on Spotify's "open in the app" page the plain link to the web player.
fn address_in_page(html: &str) -> Option<Url> {
    let document = Html::parse_document(html);
    let selector = Selector::parse(r#"meta[property="og:url"], a[href]"#).ok()?;
    document
        .select(&selector)
        .filter_map(|tag| tag.value().attr("content").or(tag.value().attr("href")))
        .filter_map(|address| Url::parse(address).ok())
        .find(|url| url.host_str() == Some(LINK))
}

#[cfg(test)]
mod tests {
    use super::address_in_page;

    fn found(html: &str) -> Option<String> {
        address_in_page(html).map(Into::into)
    }

    #[test]
    fn finds_the_address_in_a_short_link_page() {
        let track = Some("https://open.spotify.com/track/7xtG".to_string());
        assert_eq!(found(r#"<meta property="og:url" content="https://open.spotify.com/track/7xtG">"#), track);
        assert_eq!(
            found(r#"<meta property="og:url" content="https://spotify.app.link/x"><a href="/help">?</a>
                     <a class="secondary-action" href="https://open.spotify.com/track/7xtG">web player</a>"#),
            track
        );
        assert_eq!(found(r#"<a href="https://open.spotify.com.evil.example/track/7xtG">x</a>"#), None);
    }
}
