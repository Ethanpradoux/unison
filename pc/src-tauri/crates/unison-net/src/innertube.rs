use crate::parser::{self, ArtistPage, CollectionPage, Section, SectionsPage, YtItem};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use unison_core::model::Track;

const BASE: &str = "https://music.youtube.com/youtubei/v1";
const KEY: &str = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYFDNX30";
const CLIENT_VERSION: &str = "1.20250310.01.00";
/// Navigateur annoncé à YouTube.
pub const UA: &str = "Mozilla/5.0 (X11; Linux x86_64; rv:128.0) Gecko/20100101 Firefox/128.0";
const MAX_BODY: usize = 4 * 1024 * 1024;
/// Garde-fou pour une playlist : 20 000 titres.
const MAX_PAGES: usize = 200;

#[derive(Debug, thiserror::Error)]
pub enum NetError {
    #[error("réseau : {0}")]
    Http(#[from] reqwest::Error),
    #[error("réponse trop volumineuse")]
    TooLarge,
    #[error("réponse illisible : {0}")]
    Json(#[from] serde_json::Error),
    #[error("{0}")]
    Other(String),
}

pub type Result<T> = std::result::Result<T, NetError>;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum SearchFilter {
    Songs,
    Albums,
    Artists,
    Playlists,
}

impl SearchFilter {
    pub fn params(self) -> &'static str {
        match self {
            SearchFilter::Songs => "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D",
            SearchFilter::Albums => "EgWKAQIYAWoKEAkQChAFEAMQBA%3D%3D",
            SearchFilter::Artists => "EgWKAQIgAWoKEAkQChAFEAMQBA%3D%3D",
            SearchFilter::Playlists => "EgeKAQQoAEABagoQAxAEEAoQCRAF",
        }
    }
}

#[derive(Clone)]
pub struct InnerTube {
    http: reqwest::Client,
    gl: String,
    hl: String,
}

impl InnerTube {
    pub fn new(gl: &str, hl: &str) -> Result<Self> {
        let http = reqwest::Client::builder()
            .user_agent(UA)
            .timeout(std::time::Duration::from_secs(20))
            .build()?;
        Ok(Self { http, gl: gl.into(), hl: hl.into() })
    }

    pub fn http(&self) -> &reqwest::Client {
        &self.http
    }

    fn context(&self) -> Value {
        json!({"client": {"clientName": "WEB_REMIX", "clientVersion": CLIENT_VERSION, "hl": self.hl, "gl": self.gl}})
    }

    async fn post(&self, endpoint: &str, mut body: Value, query: &str) -> Result<Value> {
        body["context"] = self.context();
        let url = format!("{BASE}/{endpoint}?prettyPrint=false&key={KEY}{query}");
        let resp = self
            .http
            .post(url)
            .header("Origin", "https://music.youtube.com")
            .header("Referer", "https://music.youtube.com/")
            .header("X-Goog-Visitor-Id", "")
            .json(&body)
            .send()
            .await?
            .error_for_status()?;
        let bytes = resp.bytes().await?;
        if bytes.len() > MAX_BODY {
            return Err(NetError::TooLarge);
        }
        Ok(serde_json::from_slice(&bytes)?)
    }

    pub async fn search_raw(&self, q: &str, params: Option<&str>) -> Result<Value> {
        let mut b = json!({"query": q});
        if let Some(p) = params {
            b["params"] = json!(p);
        }
        self.post("search", b, "").await
    }

    pub async fn suggestions_raw(&self, input: &str) -> Result<Value> {
        self.post("music/get_search_suggestions", json!({"input": input}), "").await
    }

    pub async fn browse_raw(&self, browse_id: &str, params: Option<&str>) -> Result<Value> {
        let mut b = json!({"browseId": browse_id});
        if let Some(p) = params {
            b["params"] = json!(p);
        }
        self.post("browse", b, "").await
    }

    pub async fn browse_continuation_raw(&self, token: &str) -> Result<Value> {
        let q = format!("&ctoken={t}&continuation={t}&type=next", t = urlenc(token));
        self.post("browse", json!({}), &q).await
    }

    pub async fn next_raw(&self, video_id: &str, playlist_id: Option<&str>) -> Result<Value> {
        let mut b = json!({"videoId": video_id, "isAudioOnly": true});
        if let Some(p) = playlist_id {
            b["playlistId"] = json!(p);
        }
        self.post("next", b, "").await
    }

    // ---- API typée ----

    pub async fn search(&self, query: &str, filter: SearchFilter) -> Result<Vec<YtItem>> {
        let v = self.search_raw(query, Some(filter.params())).await?;
        Ok(parser::search_items(&v))
    }

    pub async fn suggestions(&self, input: &str) -> Result<Vec<String>> {
        Ok(parser::suggestions(&self.suggestions_raw(input).await?))
    }

    pub async fn home(&self) -> Result<Vec<Section>> {
        let charts = self.browse_raw("FEmusic_charts", None);
        let main = async {
            let mut out = vec![];
            let mut page: SectionsPage = parser::sections_page(&self.browse_raw("FEmusic_home", None).await?);
            out.extend(page.sections.clone());
            for _ in 0..2 {
                let Some(tok) = page.continuation.clone() else { break };
                match self.browse_continuation_raw(&tok).await {
                    Ok(v) => {
                        page = parser::sections_page(&v);
                        out.extend(page.sections.clone());
                    }
                    Err(_) => break,
                }
            }
            Ok::<_, NetError>(out)
        };
        let (main, charts) = futures::join!(main, charts);
        let mut out = main?;
        if let Ok(c) = charts {
            out.extend(parser::sections(&c).into_iter().filter(|s| !s.items.is_empty() && !s.title.trim().is_empty()));
        }
        let mut seen = std::collections::HashSet::new();
        Ok(out.into_iter().filter(|s| !s.title.trim().is_empty() && seen.insert(s.title.clone())).collect())
    }

    /// Un album ou une playlist, avec tous ses titres.
    pub async fn collection(&self, browse_id: &str) -> Result<CollectionPage> {
        let root = self.browse_raw(browse_id, None).await?;
        let page = parser::collection(&root, browse_id);
        let next = if page.is_album { None } else { parser::collection_continuation(&root) };
        let fetch = |token: String| async move {
            match self.browse_continuation_raw(&token).await {
                Ok(v) => Ok(v),
                Err(_) => self.browse_continuation_raw(&token).await,
            }
        };
        Ok(complete(page, next, fetch).await)
    }

    pub async fn artist(&self, browse_id: &str) -> Result<ArtistPage> {
        Ok(parser::artist(&self.browse_raw(browse_id, None).await?))
    }

    pub async fn browse(&self, browse_id: &str, params: Option<&str>) -> Result<Vec<Section>> {
        let v = self.browse_raw(browse_id, params).await?;
        Ok(parser::sections(&v).into_iter().filter(|s| !s.items.is_empty()).collect())
    }

    pub async fn radio(&self, video_id: &str) -> Result<Vec<Track>> {
        let v = self.next_raw(video_id, Some(&format!("RDAMVM{video_id}"))).await?;
        Ok(parser::radio(&v, video_id))
    }

    pub async fn related(&self, video_id: &str) -> Result<Vec<Section>> {
        let v = self.next_raw(video_id, None).await?;
        match parser::related_id(&v) {
            Some(id) => self.browse(&id, None).await,
            None => Ok(vec![]),
        }
    }

    pub async fn track(&self, video_id: &str) -> Result<Option<Track>> {
        let v = self.next_raw(video_id, None).await?;
        Ok(parser::seed(&v, video_id))
    }
}

/// Ajoute à `page` les morceaux suivants. Un morceau qui manque laisse la liste incomplète, et le dit.
async fn complete<F, Fut>(mut page: CollectionPage, mut next: Option<String>, fetch: F) -> CollectionPage
where
    F: Fn(String) -> Fut,
    Fut: Future<Output = Result<Value>>,
{
    for _ in 0..MAX_PAGES {
        let Some(token) = next.take() else { break };
        let Ok(root) = fetch(token.clone()).await else {
            page.info = format!("{}{}liste incomplète (connexion)", page.info, if page.info.is_empty() { "" } else { " · " });
            break;
        };
        let (tracks, after) = parser::tracks_page(&root);
        // Une suite vide ou qui renvoie à elle-même ne mène nulle part.
        next = after.filter(|t| *t != token && !tracks.is_empty());
        let cover = &page.thumbnail;
        page.tracks.extend(tracks.into_iter().map(|t| if t.cover.is_empty() { Track { cover: cover.clone(), ..t } } else { t }));
    }
    page
}

fn urlenc(s: &str) -> String {
    s.bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => (b as char).to_string(),
            _ => format!("%{b:02X}"),
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn page(ids: &[&str], next: Option<&str>) -> Value {
        let mut items: Vec<Value> = ids
            .iter()
            .map(|id| json!({"musicResponsiveListItemRenderer": {"playlistItemData": {"videoId": id}, "flexColumns": [{"x": {"text": {"runs": [{"text": id}]}}}]}}))
            .collect();
        if let Some(t) = next {
            items.push(json!({"continuationItemRenderer": {"continuationEndpoint": {"continuationCommand": {"token": t}}}}));
        }
        json!({"appendContinuationItemsAction": {"continuationItems": items}})
    }

    #[tokio::test]
    async fn a_long_playlist_is_read_to_its_end() {
        let start = parser::collection(&json!({}), "VLx");
        let full = complete(start.clone(), Some("1".into()), |t| async move { Ok(match t.as_str() {
            "1" => page(&["a", "b"], Some("2")),
            "2" => page(&["c"], Some("2")),
            _ => panic!("page redemandée : {t}"),
        }) })
        .await;
        assert_eq!(full.tracks.iter().map(|t| t.id.as_str()).collect::<Vec<_>>(), ["a", "b", "c"]);
        assert_eq!(full.info, "");
        let cut = complete(start, Some("1".into()), |t| async move { if t == "1" { Ok(page(&["a"], Some("2"))) } else { Err(NetError::Other("coupé".into())) } }).await;
        assert_eq!(cut.tracks.len(), 1);
        assert!(cut.info.contains("incomplète"));
    }
}
