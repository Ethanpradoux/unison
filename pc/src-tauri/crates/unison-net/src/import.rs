//! Cherche sur YouTube Music les titres d'une liste importée, en distinguant « introuvable » de « connexion coupée ».
use crate::innertube::{InnerTube, SearchFilter};
use crate::matcher::best_entry;
use crate::parser::YtItem;
use futures::StreamExt;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::Duration;
use unison_core::csv_import::Entry;
use unison_core::model::Track;

const TRIES: u32 = 3;
const PAUSE: Duration = if cfg!(test) { Duration::from_millis(1) } else { Duration::from_secs(1) };
/// Après autant de lignes de suite sans réponse, la connexion est coupée : inutile d'insister.
const GIVE_UP: usize = 5;

#[derive(Debug, Default)]
pub struct Import {
    pub found: Vec<Track>,
    /// Cherchés sans résultat convenable.
    pub missing: Vec<Entry>,
    /// Pas cherchés, faute de réponse : à réessayer.
    pub failed: Vec<Entry>,
}

pub async fn find_all(yt: &InnerTube, entries: Vec<Entry>) -> Import {
    run(entries, |en| async move {
        let hits = yt.search(&format!("{} {}", en.title, en.artist), SearchFilter::Songs).await.map_err(|e| e.to_string())?;
        Ok(best_entry(&en, hits.into_iter().filter_map(|i| if let YtItem::Song(t) = i { Some(t) } else { None })))
    })
    .await
}

async fn run<F, Fut>(entries: Vec<Entry>, search: F) -> Import
where
    F: Fn(Entry) -> Fut,
    Fut: Future<Output = Result<Option<Track>, String>>,
{
    let (search, refused) = (&search, &AtomicUsize::new(0));
    let results: Vec<(Entry, Option<Option<Track>>)> = futures::stream::iter(entries)
        .map(|en| async move {
            for i in 0..TRIES {
                if refused.load(Ordering::Relaxed) >= GIVE_UP {
                    break;
                }
                if i > 0 {
                    tokio::time::sleep(PAUSE * i).await;
                }
                if let Ok(hit) = search(en.clone()).await {
                    refused.store(0, Ordering::Relaxed);
                    return (en, Some(hit));
                }
            }
            refused.fetch_add(1, Ordering::Relaxed);
            (en, None)
        })
        .buffered(3)
        .collect()
        .await;
    let mut out = Import::default();
    for (en, r) in results {
        match r {
            Some(Some(t)) => out.found.push(t),
            Some(None) => out.missing.push(en),
            None => out.failed.push(en),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::Mutex;

    fn entries(names: &[&str]) -> Vec<Entry> {
        names.iter().map(|n| Entry { title: n.to_string(), artist: String::new() }).collect()
    }

    #[tokio::test]
    async fn a_failed_search_is_retried_and_told_apart() {
        let tries = Mutex::new(0);
        let out = run(entries(&["ok", "hésite", "absent", "coupé"]), |en| {
            let r = match en.title.as_str() {
                "absent" => Ok(None),
                "coupé" => Err("réseau".into()),
                "hésite" if { *tries.lock().unwrap() += 1; *tries.lock().unwrap() < 2 } => Err("réseau".into()),
                _ => Ok(Some(Track { id: en.title.clone(), ..Default::default() })),
            };
            async move { r }
        })
        .await;
        assert_eq!(out.found.iter().map(|t| t.id.as_str()).collect::<Vec<_>>(), ["ok", "hésite"]);
        assert_eq!((out.missing, out.failed), (entries(&["absent"]), entries(&["coupé"])));
    }

    #[tokio::test]
    async fn without_network_the_import_stops_early() {
        let calls = AtomicUsize::new(0);
        let out = run((0..200).map(|i| Entry { title: i.to_string(), artist: String::new() }).collect(), |_| {
            calls.fetch_add(1, Ordering::Relaxed);
            async { Err("réseau".into()) }
        })
        .await;
        assert_eq!(out.failed.len(), 200);
        assert!(calls.load(Ordering::Relaxed) < 40);
    }
}
