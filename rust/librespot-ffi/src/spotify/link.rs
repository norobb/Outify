use crate::spotify::client::SpotifyClient;
use reqwest::Url;
use scraper::{Html, Selector};

const SHORTLINK: &str = "spotify.link";
const LINK: &str = "open.spotify.com";

impl SpotifyClient {
    pub async fn extract_socialsession_token(&self, url: String) -> Option<String> {
        let resolved = self.resolve_link(url).await?;
        let segments: Vec<_> = resolved.path_segments()?.collect();

        if segments.first()? != &"socialsession" {
            return None;
        }

        Some(segments.get(1)?.to_string())
    }

    /// Token of a Blend invitation: `open.spotify.com/blend/taste-match/<token>`.
    pub async fn extract_blend_token(&self, url: String) -> Option<String> {
        let resolved = self.resolve_link(url).await?;
        let segments: Vec<_> = resolved.path_segments()?.collect();

        if segments.first()? != &"blend" {
            return None;
        }

        // The token is the last segment: `blend/taste-match/<token>` or `blend/<token>`.
        let token = segments.get(1..)?.last()?;
        crate::blend::is_token(token).then(|| token.to_string())
    }

    /// Follows a spotify.link short link to its open.spotify.com address.
    async fn resolve_link(&self, url: String) -> Option<Url> {
        let parsed = Url::parse(&url).ok()?;

        let resolved = if parsed.host_str()? == SHORTLINK {
            let response = self.client.get(parsed).send().await.ok()?;

            let html = response.text().await.ok()?;
            let document = Html::parse_document(&html);

            let selector = Selector::parse(r#"meta[property="og:url"]"#).ok()?;

            let og_url = document.select(&selector).next()?.value().attr("content")?;

            Url::parse(og_url).ok()?
        } else {
            parsed
        };

        (resolved.host_str()? == LINK).then_some(resolved)
    }
}
