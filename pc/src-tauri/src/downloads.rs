//! Téléchargements hors ligne : le flux audio est enregistré tel quel (m4a), lu en priorité par le lecteur.
use serde::Serialize;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncSeekExt, AsyncWriteExt};
use tokio::sync::Semaphore;
use unison_core::model::Track;
use unison_library::{download_state as ds, Library};
use unison_net::resolve::Resolver;
use unison_net::innertube::{InnerTube, UA};
use unison_net::saavn::{self, Saavn};
use unison_session::files;

#[derive(Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Progress {
    pub id: String,
    pub state: i64,
    pub bytes: i64,
    pub total: i64,
}

const CHUNK: u64 = 2 * 1024 * 1024;
/// La progression est redite à ce rythme.
const TOLD_EVERY: u64 = 256 * 1024;
/// Essais de suite sans rien recevoir avant d'abandonner.
const TRIES: u32 = 5;
/// Adresses redemandées au plus pour un titre, quand la sienne est refusée.
const RENEWALS: u32 = 3;
const PAUSE: Duration = if cfg!(test) { Duration::from_millis(5) } else { Duration::from_secs(1) };

pub struct Manager {
    pub dir: PathBuf,
    http: reqwest::Client,
    sem: Arc<Semaphore>,
}

impl Manager {
    pub fn new(dir: PathBuf) -> Self {
        let _ = std::fs::create_dir_all(&dir);
        // Pas de durée totale : sur un réseau lent, une tranche peut prendre des minutes. Seul le silence est une panne.
        let http = reqwest::Client::builder().user_agent(UA).connect_timeout(Duration::from_secs(15)).read_timeout(Duration::from_secs(30)).build().unwrap_or_default();
        Self { dir, http, sem: Arc::new(Semaphore::new(2)) }
    }

    pub fn path(&self, id: &str) -> PathBuf {
        files::path(&self.dir, id, "m4a")
    }

    pub fn remove(&self, id: &str) {
        files::remove(&self.dir, id, "m4a");
        files::remove(&self.dir, id, "part");
    }

    pub fn enqueue(&self, spawn: impl FnOnce(std::pin::Pin<Box<dyn std::future::Future<Output = ()> + Send>>), notify: impl Fn(Progress) + Send + Sync + 'static, lib: Arc<Library>, resolver: Resolver, (saavn, kbps): (Saavn, u32), yt: InnerTube, track: Track) {
        if self.path(&track.id).exists() {
            let _ = lib.upsert_download(&track, ds::DONE, 0, 0, 140);
            return;
        }
        let _ = lib.upsert_download(&track, ds::QUEUED, 0, 0, 0);
        let (sem, dir, http) = (self.sem.clone(), self.dir.clone(), self.http.clone());
        spawn(Box::pin(async move {
            let _permit = sem.acquire().await;
            let emit = |state: i64, bytes: i64, total: i64| {
                notify(Progress { id: track.id.clone(), state, bytes, total });
            };
            emit(ds::DOWNLOADING, 0, 0);
            let _ = lib.upsert_download(&track, ds::DOWNLOADING, 0, 0, 140);
            let res: Result<(), String> = async {
                let mut from = match unison_net::addon::split_id(&track.id) {
                    Some((saavn::ID, token)) => Origin::Saavn(saavn, token.to_string(), kbps),
                    _ => Origin::YouTube(resolver.clone(), track.id.clone()),
                };
                let link = match (from.link().await, &from) {
                    // Fichier retiré de JioSaavn : on télécharge le même titre depuis YouTube Music, comme à la lecture.
                    (Err(_), Origin::Saavn(..)) => {
                        from = Origin::YouTube(resolver, unison_session::youtube_match(&yt, &track).await?);
                        from.link().await?
                    }
                    (link, _) => link?,
                };
                let part = files::new_path(&dir, &track.id, "part");
                let renew = || -> Renewed {
                    let from = from.clone();
                    Box::pin(async move { from.renew().await })
                };
                save(&http, &part, link, renew, |bytes, total| emit(ds::DOWNLOADING, bytes as i64, total.unwrap_or(0) as i64)).await?;
                tokio::fs::rename(&part, files::new_path(&dir, &track.id, "m4a")).await.map_err(|e| e.to_string())?;
                Ok(())
            }
            .await;
            match res {
                Ok(()) => {
                    let size = std::fs::metadata(files::path(&dir, &track.id, "m4a")).map(|m| m.len() as i64).unwrap_or(0);
                    let _ = lib.upsert_download(&track, ds::DONE, size, size, 140);
                    emit(ds::DONE, size, size);
                }
                Err(_) => {
                    files::remove(&dir, &track.id, "part");
                    let _ = lib.upsert_download(&track, ds::FAILED, 0, 0, 140);
                    emit(ds::FAILED, 0, 0);
                }
            }
        }));
    }
}

/// D'où vient le fichier, pour redemander son adresse.
#[derive(Clone)]
enum Origin {
    Saavn(Saavn, String, u32),
    YouTube(Resolver, String),
}

impl Origin {
    async fn link(&self) -> Result<Link, String> {
        match self {
            Origin::Saavn(saavn, token, kbps) => saavn.stream(token, *kbps).await.map(|s| Link { url: s.url.to_string(), headers: s.headers, len: None }).map_err(|e| e.to_string()),
            Origin::YouTube(resolver, id) => resolver.resolve(id).await.map(|s| Link { url: s.url, headers: s.headers, len: s.content_length }).map_err(|e| e.to_string()),
        }
    }

    /// Une autre adresse : la précédente est refusée.
    async fn renew(&self) -> Option<Link> {
        if let Origin::YouTube(resolver, id) = self {
            resolver.invalidate(id).await;
        }
        self.link().await.ok()
    }
}

type Renewed = std::pin::Pin<Box<dyn Future<Output = Option<Link>> + Send>>;

struct Link {
    url: String,
    headers: Vec<(String, String)>,
    len: Option<u64>,
}

/// Enregistre `link` dans `path`, par tranches. Une coupure reprend là où elle s'est produite ; une adresse refusée est
/// redemandée avec `renew`.
async fn save(http: &reqwest::Client, path: &Path, mut link: Link, renew: impl Fn() -> Renewed, progress: impl Fn(u64, Option<u64>)) -> Result<(), String> {
    let text = |e: std::io::Error| e.to_string();
    let mut file = tokio::fs::File::create(path).await.map_err(text)?;
    let (mut pos, mut told) = (0u64, 0u64);
    let (mut tries, mut renewals) = (0, 0);
    let mut total = link.len;
    loop {
        let mut req = http.get(&link.url).header("Range", format!("bytes={}-{}", pos, pos + CHUNK - 1));
        for (k, v) in link.headers.iter().filter(|(k, _)| !k.eq_ignore_ascii_case("range")) {
            req = req.header(k.as_str(), v.as_str());
        }
        let mut error = String::from("rien reçu");
        let start = pos;
        match req.send().await {
            Err(e) => error = e.to_string(),
            Ok(resp) => match resp.status().as_u16() {
                416 if pos > 0 => break,
                403 => {
                    renewals += 1;
                    let fresh = if renewals > RENEWALS { None } else { renew().await };
                    let Some(fresh) = fresh else { return Err("HTTP 403".into()) };
                    // Sauf même taille connue, c'est peut-être un autre fichier : ses octets ne se raccorderaient pas.
                    if fresh.len.is_none() || fresh.len != total {
                        restart(&mut file).await.map_err(text)?;
                        (pos, told, total) = (0, 0, fresh.len);
                    }
                    link = fresh;
                    continue;
                }
                code @ (200 | 206) => {
                    // La plage demandée a été ignorée : tout le fichier arrive, depuis le début.
                    if code == 200 && pos > 0 {
                        restart(&mut file).await.map_err(text)?;
                        (pos, told) = (0, 0);
                    }
                    let whole = code == 200;
                    total = resp.content_length_total().or(if whole { resp.content_length() } else { None }).or(total);
                    let (from, mut resp, mut cut) = (pos, resp, false);
                    loop {
                        match resp.chunk().await {
                            Ok(Some(bytes)) => {
                                file.write_all(&bytes).await.map_err(text)?;
                                pos += bytes.len() as u64;
                                if pos - told >= TOLD_EVERY {
                                    told = pos;
                                    progress(pos, total);
                                }
                            }
                            Ok(None) => break,
                            Err(e) => {
                                (error, cut) = (e.to_string(), true);
                                break;
                            }
                        }
                    }
                    let done = match total {
                        Some(total) => pos >= total,
                        None => !cut && pos > 0 && (whole || pos - from < CHUNK),
                    };
                    if done {
                        break;
                    }
                }
                code @ (408 | 429 | 500..) => error = format!("HTTP {code}"),
                code => return Err(format!("HTTP {code}")),
            },
        }
        if pos > start {
            tries = 0;
            continue;
        }
        tries += 1;
        if tries >= TRIES {
            return Err(error);
        }
        tokio::time::sleep(PAUSE * tries).await;
    }
    file.flush().await.map_err(text)
}

async fn restart(file: &mut tokio::fs::File) -> std::io::Result<()> {
    file.set_len(0).await?;
    file.rewind().await.map(|_| ())
}

trait TotalLen {
    fn content_length_total(&self) -> Option<u64>;
}

impl TotalLen for reqwest::Response {
    fn content_length_total(&self) -> Option<u64> {
        self.headers().get("content-range").and_then(|v| v.to_str().ok()).and_then(|v| v.rsplit('/').next()).and_then(|v| v.parse().ok())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};

    /// Sert `data` par tranches. « /cut » coupe au milieu de chaque tranche, « /refused » refuse la suite, « /whole »
    /// ignore les plages.
    fn server(data: Arc<Vec<u8>>) -> String {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let url = format!("http://{}", listener.local_addr().unwrap());
        std::thread::spawn(move || {
            for socket in listener.incoming() {
                let (mut socket, mut request, mut buf) = (socket.unwrap(), vec![], [0u8; 1024]);
                while !request.windows(4).any(|w| w == b"\r\n\r\n") {
                    let n = socket.read(&mut buf).unwrap();
                    request.extend_from_slice(&buf[..n]);
                }
                let request = String::from_utf8_lossy(&request).to_lowercase();
                let range = request.lines().find_map(|l| l.strip_prefix("range: bytes=")).unwrap();
                let (a, b) = range.trim().split_once('-').unwrap();
                let (a, b) = (a.parse::<usize>().unwrap(), b.parse::<usize>().unwrap().min(data.len() - 1));
                if request.starts_with("get /refused") && a > 0 {
                    let _ = socket.write_all(b"HTTP/1.1 403 Forbidden\r\ncontent-length: 0\r\nconnection: close\r\n\r\n");
                    continue;
                }
                if request.starts_with("get /whole") {
                    let _ = socket.write_all(format!("HTTP/1.1 200 OK\r\ncontent-length: {}\r\nconnection: close\r\n\r\n", data.len()).as_bytes()).and_then(|_| socket.write_all(&data));
                    continue;
                }
                let end = if request.starts_with("get /cut") { a + (b - a) / 2 } else { b };
                let head = format!("HTTP/1.1 206 Partial Content\r\ncontent-range: bytes {a}-{b}/{}\r\ncontent-length: {}\r\nconnection: close\r\n\r\n", data.len(), b - a + 1);
                let _ = socket.write_all(head.as_bytes()).and_then(|_| socket.write_all(&data[a..=end]));
            }
        });
        url
    }

    #[test]
    fn a_download_survives_cuts_and_refusals() {
        let data: Arc<Vec<u8>> = Arc::new((0..5_000_000).map(|i| (i % 251) as u8).collect());
        let url = server(data.clone());
        let link = |path: &str, len| Link { url: format!("{url}{path}"), headers: vec![], len };
        let path = std::env::temp_dir().join(format!("unison-save-{}.part", std::process::id()));
        let http = reqwest::Client::new();
        let size = Some(data.len() as u64);
        tokio::runtime::Runtime::new().unwrap().block_on(async {
            for (first, fresh) in [("/a", None), ("/cut", None), ("/whole", None), ("/refused", size), ("/refused", None)] {
                save(&http, &path, link(first, None), || { let l = Some(link("/a", fresh)); Box::pin(async move { l }) }, |_, _| {}).await.unwrap();
                assert!(std::fs::read(&path).unwrap() == *data, "{first} {fresh:?}");
            }
            assert!(save(&http, &path, link("/refused", None), || { let l = None; Box::pin(async move { l }) }, |_, _| {}).await.is_err());
            assert!(save(&http, &path, link("/refused", None), || { let l = Some(link("/refused", size)); Box::pin(async move { l }) }, |_, _| {}).await.is_err());
        });
        let _ = std::fs::remove_file(&path);
    }
}
