//! Synchro de la bibliothèque avec le compte Unison : historique d'écoute, favoris et playlists.
pub mod merge;
pub mod remote;
pub mod resume;

use merge::{Linked, PlaylistAction, Remote};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use std::collections::{BTreeMap, BTreeSet};
use std::path::PathBuf;
use std::sync::Arc;
use unison_core::model::Track;
use unison_library::{Library, PlayEvent};
use unison_net::account::{Account, KEY, URL};

const PAGE: usize = 1000;
const CHUNK: usize = 500;
/// Même sans changement signalé, tout est relu à ce rythme, au cas où une marque aurait été manquée.
const FULL_EVERY_MS: i64 = 30 * 60_000;

/// Date du dernier changement enregistré sur le compte, table par table (renvoyée par `sync_marks`).
#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(rename_all = "snake_case", default)]
pub struct Marks {
    pub favorites: Option<String>,
    pub playlists: Option<String>,
    pub play_events: Option<String>,
}

/// Ce que la dernière synchro réussie a vu du compte.
#[derive(Debug, Clone)]
struct Seen {
    user: String,
    marks: Marks,
    full_at: i64,
}

/// Les parties de la synchro à refaire. `seen` est None au lancement, et `marks` None si le serveur ne sait pas
/// encore les donner : tout est alors relu, comme avant.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Parts {
    pub plays: bool,
    pub favorites: bool,
    pub playlists: bool,
}

pub fn parts_due(seen: Option<(&Marks, i64)>, marks: Option<&Marks>, now: i64) -> Parts {
    let (Some((before, full_at)), Some(marks)) = (seen, marks) else { return Parts { plays: true, favorites: true, playlists: true } };
    let stale = now - full_at >= FULL_EVERY_MS;
    Parts {
        plays: stale || before.play_events != marks.play_events,
        favorites: stale || before.favorites != marks.favorites,
        playlists: stale || before.playlists != marks.playlists,
    }
}

/// Une pochette qui a un sens sur un autre appareil : une adresse web. Un fichier ou une image de cet ordinateur
/// (`asset://`, chemin local) n'est pas envoyé.
pub fn shared_cover(cover: &str) -> &str {
    if cover.starts_with("https://") || cover.starts_with("http://") { cover } else { "" }
}

/// Ce qu'on retient d'une synchro à l'autre, pour un compte donné.
#[derive(Debug, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
struct State {
    user_id: String,
    favorites: BTreeSet<String>,
    playlists: BTreeMap<String, Linked>,
    /// Dernière écoute de cet appareil envoyée.
    pushed: i64,
    /// Dates serveur des écoutes reçues. On repart de l'avant-dernière : une écoute enregistrée pendant la
    /// synchro précédente n'est pas perdue, et les doublons sont ignorés.
    cursor: String,
    previous_cursor: String,
    /// L'historique a été effacé ici : il reste à l'effacer du compte.
    clear_plays: bool,
}

/// Ce qu'une synchro a changé sur cet appareil.
#[derive(Debug, Default, Clone, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Report {
    pub plays: usize,
    pub favorites: usize,
    pub playlists: usize,
    /// Des favoris ou des playlists ont été envoyés : les autres appareils peuvent en être prévenus.
    #[serde(skip)]
    pub sent: bool,
    /// Cet ordinateur garde la bibliothèque d'un autre compte : rien n'a été synchronisé, il faut choisir (voir
    /// [`Syncer::adopt`]).
    pub other_account: bool,
    /// Playlists que le serveur n'accepte pas (trop longues, ou trop nombreuses) : elles restent sur cet appareil, le
    /// reste est synchronisé.
    pub refused: Vec<String>,
}

impl Report {
    pub fn changed(&self) -> bool {
        self.plays + self.favorites + self.playlists > 0
    }
}

pub struct Syncer {
    account: Arc<Account>,
    library: Arc<Library>,
    state_path: PathBuf,
    device: String,
    rest: String,
    key: String,
    http: reqwest::Client,
    lock: tokio::sync::Mutex<()>,
    seen: std::sync::Mutex<Option<Seen>>,
}

impl Syncer {
    pub fn new(account: Arc<Account>, library: Arc<Library>, state_path: PathBuf, device: String) -> Self {
        Self::with_server(account, library, state_path, device, format!("{URL}/rest/v1"), KEY.into())
    }

    pub fn with_server(account: Arc<Account>, library: Arc<Library>, state_path: PathBuf, device: String, rest: String, key: String) -> Self {
        let http = reqwest::Client::builder().timeout(std::time::Duration::from_secs(30)).build().unwrap_or_default();
        Self { account, library, state_path, device, rest, key, http, lock: Default::default(), seen: Default::default() }
    }

    /// Une synchro. Les écoutes faites ici partent toujours ; le reste n'est relu que s'il a changé sur le compte
    /// (d'après `sync_marks`) ou ici. Ne fait rien si l'on n'est pas connecté.
    pub async fn run(&self) -> Result<Report, String> {
        let _guard = self.lock.lock().await;
        let Some(user) = self.account.user_id().await else { return Ok(Report::default()) };
        let token = self.account.access_token().await.ok_or("Connexion au compte impossible pour l'instant")?;
        let mut state = self.read_state();
        // La dernière synchro était celle d'un autre compte : rien ne part avant que l'utilisateur ait choisi.
        if !state.user_id.is_empty() && state.user_id != user {
            return Ok(Report { other_account: true, ..Default::default() });
        }
        if state.user_id != user {
            state = State { user_id: user.clone(), ..Default::default() };
        }
        let mut report = Report::default();
        if state.clear_plays {
            self.delete_all(&token, "play_events", &user).await?;
            state.clear_plays = false;
            self.save(&state)?;
        }
        // Chaque partie est enregistrée dès qu'elle a réussi.
        self.push_plays(&token, &mut state).await?;
        self.save(&state)?;
        let now = now_ms();
        let marks = self.marks(&token).await;
        let seen = self.seen.lock().unwrap().clone().filter(|s| s.user == user);
        let due = parts_due(seen.as_ref().map(|s| (&s.marks, s.full_at)), marks.as_ref(), now);
        if due.plays {
            report.plays = self.pull_plays(&token, &mut state).await?;
            self.save(&state)?;
        }
        if due.favorites || self.favorites_changed(&state)? {
            report.favorites = self.sync_favorites(&token, &mut state, &mut report.sent).await?;
            self.save(&state)?;
        }
        if due.playlists || self.playlists_changed(&state)? {
            report.playlists = self.sync_playlists(&token, &mut state, &mut report).await?;
            self.save(&state)?;
        }
        // Ce qu'on vient d'envoyer déplace les marques : la prochaine fois, cette partie sera relue une fois de plus.
        *self.seen.lock().unwrap() = marks.map(|marks| {
            let everything = due == Parts { plays: true, favorites: true, playlists: true };
            let full_at = match &seen {
                Some(s) if !everything => s.full_at,
                _ => now,
            };
            Seen { user, marks, full_at }
        });
        Ok(report)
    }

    /// Les marques du compte, ou None si le serveur ne les donne pas (migration pas encore appliquée).
    async fn marks(&self, token: &str) -> Option<Marks> {
        serde_json::from_value(self.rpc(token, "sync_marks").await?).ok()
    }

    fn favorites_changed(&self, state: &State) -> Result<bool, String> {
        let local: BTreeSet<String> = self.library.favorite_rows().map_err(text)?.into_iter().map(|(t, _)| t.id).collect();
        Ok(local != state.favorites)
    }

    fn playlists_changed(&self, state: &State) -> Result<bool, String> {
        let local: BTreeMap<i64, String> =
            self.library.playlist_rows().map_err(text)?.into_iter().map(|(pid, name, _, tracks)| (pid, signature(&name, &tracks))).collect();
        Ok(!merge::playlists_unchanged(&local, &state.playlists))
    }

    fn read_state(&self) -> State {
        std::fs::read_to_string(&self.state_path).ok().and_then(|t| serde_json::from_str(&t).ok()).unwrap_or_default()
    }

    /// Vrai si cet ordinateur garde la bibliothèque d'un autre compte que celui connecté.
    pub async fn other_account(&self) -> bool {
        let Some(user) = self.account.user_id().await else { return false };
        let state = self.read_state();
        !state.user_id.is_empty() && state.user_id != user
    }

    /// Réponse à [`Report::other_account`] : `keep_here` ajoute la bibliothèque de cet ordinateur au compte connecté ;
    /// sinon favoris, playlists et historique d'ici sont effacés avant de recevoir ceux du compte.
    pub async fn adopt(&self, keep_here: bool) -> Result<Report, String> {
        {
            let _guard = self.lock.lock().await;
            let Some(user) = self.account.user_id().await else { return Ok(Report::default()) };
            if !keep_here {
                for (t, _) in self.library.favorite_rows().map_err(text)? {
                    self.library.remove_favorite(&t.id).map_err(text)?;
                }
                for (pid, ..) in self.library.playlist_rows().map_err(text)? {
                    self.library.delete_playlist(pid).map_err(text)?;
                }
                self.library.clear_history().map_err(text)?;
            }
            self.save(&State { user_id: user, ..Default::default() })?;
        }
        self.run().await
    }

    /// L'historique vient d'être effacé ici : il l'est aussi du compte, à cette synchro ou à la suivante. Si cet
    /// ordinateur garde la bibliothèque d'un autre compte, rien ne part : effacer ne répond pas à [`Report::other_account`].
    pub async fn forget_plays(&self) -> Result<Report, String> {
        self.mark_plays_forgotten().await?;
        self.run().await
    }

    /// Comme [`Self::forget_plays`], mais laisse l'effacement du compte à la prochaine synchro.
    pub async fn mark_plays_forgotten(&self) -> Result<(), String> {
        let _guard = self.lock.lock().await;
        let Some(user) = self.account.user_id().await else { return Ok(()) };
        let mut state = self.read_state();
        if !state.user_id.is_empty() && state.user_id != user {
            return Ok(());
        }
        state.user_id = user;
        state.clear_plays = true;
        self.save(&state)
    }

    fn save(&self, state: &State) -> Result<(), String> {
        let body = serde_json::to_string(state).map_err(text)?;
        std::fs::write(&self.state_path, body).map_err(text)
    }

    // ---- reprise de lecture ----

    /// Dit au compte ce que joue cet appareil. Sans effet si l'on n'est pas connecté. L'heure est mise par le serveur.
    pub async fn publish_playback(&self, now: &resume::Playing, device_name: &str) -> Result<(), String> {
        let Some(token) = self.account.access_token().await else { return Ok(()) };
        let row = json!({
            "device": self.device, "device_name": cut(device_name, 64), "track": short(&now.track),
            "position_ms": now.position_ms.max(0), "playing": now.playing, "changed_at": now_ms(),
        });
        self.upsert(&token, "playback_state", "user_id", "merge-duplicates", &[row]).await
    }

    /// Ce qu'un autre appareil du compte écoute, ou écoutait il y a peu. L'âge de la ligne vient du serveur
    /// (`my_playback`), pour qu'une horloge décalée ici ne fausse pas la position ; sans la migration, on lit la table.
    pub async fn remote_playback(&self) -> Result<Option<resume::Offer>, String> {
        let Some(token) = self.account.access_token().await else { return Ok(None) };
        let at = now_ms();
        let row = match self.rpc(&token, "my_playback").await {
            Some(v) => v,
            None => self.get(&token, "playback_state", &[("select", "*".to_string())]).await?.into_iter().next().unwrap_or(Value::Null),
        };
        if row.is_null() {
            return Ok(None);
        }
        let changed_at = match row["age_ms"].as_i64() {
            Some(age) => at - age,
            None => number(&row, "changed_at"),
        };
        let Ok(track) = serde_json::from_value(row["track"].clone()) else { return Ok(None) };
        let remote = resume::Remote {
            device: string(&row, "device"),
            device_name: string(&row, "device_name"),
            track,
            position_ms: number(&row, "position_ms"),
            playing: flag(&row, "playing"),
            changed_at,
        };
        Ok(resume::offer(remote, &self.device, at))
    }

    /// Appelle une fonction du serveur sans argument ; None si elle n'existe pas (migration pas encore appliquée)
    /// ou si le serveur est injoignable.
    async fn rpc(&self, token: &str, name: &str) -> Option<Value> {
        let res = self
            .http
            .post(format!("{}/rpc/{name}", self.rest))
            .header("apikey", &self.key)
            .bearer_auth(token)
            .json(&json!({}))
            .send()
            .await
            .ok()?;
        if !res.status().is_success() {
            return None;
        }
        res.json().await.ok()
    }

    // ---- écoutes ----

    async fn push_plays(&self, token: &str, state: &mut State) -> Result<(), String> {
        loop {
            let events = self.library.local_events_after(state.pushed, CHUNK as i64).map_err(text)?;
            let Some(last) = events.last().map(|e| e.seq) else { return Ok(()) };
            let rows: Vec<Value> = events
                .iter()
                .filter(|e| !e.track.id.is_empty() && e.track.id.chars().count() <= 128 && e.played_at > 0)
                .map(|e| {
                    json!({
                        "device": self.device, "seq": e.seq, "track_id": e.track.id,
                        "title": cut(&e.track.title, 300), "artist": cut(&e.track.artist, 300), "album": cut(&e.track.album, 300),
                        "cover": cut(shared_cover(&e.track.cover), 600), "duration_ms": e.track.duration_ms.clamp(0, 86_400_000), "played_at": e.played_at,
                    })
                })
                .collect();
            self.upsert(token, "play_events", "user_id,device,seq", "ignore-duplicates", &rows).await?;
            state.pushed = last;
        }
    }

    async fn pull_plays(&self, token: &str, state: &mut State) -> Result<usize, String> {
        let since = state.previous_cursor.clone();
        let mut newest = state.cursor.clone();
        let mut added = 0;
        let mut offset = 0;
        loop {
            let mut query = vec![
                ("select", "*".to_string()),
                ("device", format!("neq.{}", self.device)),
                ("order", "synced_at,device,seq".into()),
                ("limit", PAGE.to_string()),
                ("offset", offset.to_string()),
            ];
            if !since.is_empty() {
                query.push(("synced_at", format!("gte.{since}")));
            }
            let rows: Vec<Value> = self.get(token, "play_events", &query).await?;
            let events: Vec<PlayEvent> = rows
                .iter()
                .map(|row| PlayEvent {
                    device: string(row, "device"),
                    seq: number(row, "seq"),
                    track: track_of(row, "track_id", "duration_ms"),
                    played_at: number(row, "played_at"),
                })
                .collect();
            // Une page entière en une transaction : des milliers d'écoutes ne font plus des milliers d'écritures.
            added += self.library.merge_events(&events).map_err(text)?;
            if let Some(last) = rows.last() {
                newest = string(last, "synced_at");
            }
            if rows.len() < PAGE {
                break;
            }
            offset += PAGE;
        }
        state.previous_cursor = std::mem::replace(&mut state.cursor, newest);
        Ok(added)
    }

    // ---- favoris ----

    async fn sync_favorites(&self, token: &str, state: &mut State, sent: &mut bool) -> Result<usize, String> {
        let remote = self.get_all(token, "favorites", "track_id").await?;
        let remote: BTreeMap<String, Value> = remote.into_iter().map(|r| (string(&r, "track_id"), r)).collect();
        let local: BTreeMap<String, (Track, i64)> = self.library.favorite_rows().map_err(text)?.into_iter().map(|(t, at)| (t.id.clone(), (t, at))).collect();
        let plan = merge::favorites(
            &local.keys().cloned().collect(),
            &state.favorites,
            &remote.iter().map(|(id, r)| (id.clone(), !flag(r, "deleted"))).collect(),
        );
        let now = now_ms();
        let rows: Vec<Value> = plan
            .push
            .iter()
            .filter_map(|(id, deleted)| {
                let (track, added_at) = match local.get(id) {
                    Some((t, at)) => (t.clone(), *at),
                    None => {
                        let r = remote.get(id)?;
                        (track_of(r, "track_id", "duration_ms"), number(r, "added_at"))
                    }
                };
                Some(json!({
                    "track_id": track.id, "title": cut(&track.title, 300), "artist": cut(&track.artist, 300),
                    "album": cut(&track.album, 300), "cover": cut(shared_cover(&track.cover), 600),
                    "duration_ms": track.duration_ms.clamp(0, 86_400_000), "explicit": track.explicit,
                    "added_at": added_at, "deleted": deleted,
                    "changed_at": merge::changed_at(now, remote.get(id).map(|r| number(r, "changed_at"))),
                }))
            })
            .collect();
        self.upsert(token, "favorites", "user_id,track_id", "merge-duplicates", &rows).await?;
        *sent |= !rows.is_empty();
        for id in &plan.add {
            if let Some(r) = remote.get(id) {
                self.library.put_favorite(&track_of(r, "track_id", "duration_ms"), number(r, "added_at")).map_err(text)?;
            }
        }
        for id in &plan.remove {
            self.library.remove_favorite(id).map_err(text)?;
        }
        state.favorites = plan.base;
        Ok(plan.add.len() + plan.remove.len())
    }

    // ---- playlists ----

    async fn sync_playlists(&self, token: &str, state: &mut State, report: &mut Report) -> Result<usize, String> {
        let remote_rows = self.get_all(token, "playlists", "id").await?;
        let by_id: BTreeMap<String, &Value> = remote_rows.iter().map(|r| (string(r, "id"), r)).collect();
        let remote: Vec<Remote> = remote_rows
            .iter()
            .map(|r| Remote {
                id: string(r, "id"),
                signature: signature(&string(r, "name"), &tracks_of(r)),
                deleted: flag(r, "deleted"),
                changed_at: number(r, "changed_at"),
            })
            .collect();
        let local: BTreeMap<i64, (String, i64, Vec<Track>)> =
            self.library.playlist_rows().map_err(text)?.into_iter().map(|(pid, name, at, tracks)| (pid, (name, at, tracks))).collect();
        let signatures = local.iter().map(|(pid, (name, _, tracks))| (*pid, signature(name, tracks))).collect();
        let actions = merge::playlists(&signatures, &state.playlists, &remote, new_uuid);

        let now = now_ms();
        let mut changed = 0;
        for action in actions {
            match action {
                PlaylistAction::Push { id, pid } => {
                    let (name, created_at, tracks) = &local[&pid];
                    let at = merge::changed_at(now, by_id.get(&id).map(|r| number(r, "changed_at")));
                    if !self.push_playlist(token, &id, name, *created_at, tracks, at).await? {
                        report.refused.push(name.clone());
                        continue;
                    }
                    report.sent = true;
                    state.playlists.insert(id, Linked { pid, signature: signature(name, tracks), changed_at: at });
                }
                PlaylistAction::Merge { id, pid } => {
                    let r = by_id[&id];
                    let (name, created_at, tracks) = &local[&pid];
                    let remote_tracks = tracks_of(r);
                    let ids = |t: &[Track]| t.iter().map(|t| t.id.clone()).collect::<Vec<_>>();
                    let (base_name, base_ids) = merge::unsign(&state.playlists[&id].signature);
                    let remote_name = string(r, "name");
                    let (merged_name, merged_ids) = merge::merge_playlist(
                        (&base_name, &base_ids),
                        (name, &ids(tracks)),
                        (&remote_name, &ids(&remote_tracks)),
                    );
                    let known: BTreeMap<&str, &Track> = remote_tracks.iter().chain(tracks.iter()).map(|t| (t.id.as_str(), t)).collect();
                    let merged: Vec<Track> = merged_ids.iter().filter_map(|id| known.get(id.as_str()).map(|t| (*t).clone())).collect();
                    let at = merge::changed_at(now, Some(number(r, "changed_at")));
                    self.library.write_playlist(Some(pid), &merged_name, *created_at, &merged).map_err(text)?;
                    changed += 1;
                    if !self.push_playlist(token, &id, &merged_name, *created_at, &merged, at).await? {
                        report.refused.push(merged_name);
                        continue;
                    }
                    report.sent = true;
                    state.playlists.insert(id, Linked { pid, signature: signature(&merged_name, &merged), changed_at: at });
                }
                PlaylistAction::PushDeleted { id } => {
                    let r = by_id[&id];
                    let row = json!({
                        "id": id, "name": string(r, "name"), "tracks": [], "created_at": number(r, "created_at"),
                        "deleted": true, "changed_at": merge::changed_at(now, Some(number(r, "changed_at"))),
                    });
                    self.upsert(token, "playlists", "user_id,id", "merge-duplicates", &[row]).await?;
                    report.sent = true;
                    state.playlists.remove(&id);
                }
                PlaylistAction::Replace { id, pid } => {
                    self.write_remote(by_id[&id], Some(pid), state)?;
                    changed += 1;
                }
                PlaylistAction::Create { id } => {
                    self.write_remote(by_id[&id], None, state)?;
                    changed += 1;
                }
                PlaylistAction::DeleteLocal { pid } => {
                    self.library.delete_playlist(pid).map_err(text)?;
                    state.playlists.retain(|_, l| l.pid != pid);
                    changed += 1;
                }
                PlaylistAction::Link { id, pid } => {
                    let r = by_id[&id];
                    let linked = Linked { pid, signature: signature(&string(r, "name"), &tracks_of(r)), changed_at: number(r, "changed_at") };
                    state.playlists.insert(id, linked);
                }
            }
        }
        // Les liens vers des playlists supprimées des deux côtés ne servent plus.
        state.playlists.retain(|id, l| local.contains_key(&l.pid) || !by_id.get(id).is_some_and(|r| flag(r, "deleted")));
        Ok(changed)
    }

    /// Envoie une playlist ; faux si le serveur refuse son contenu, ce qui ne doit pas bloquer les autres.
    async fn push_playlist(&self, token: &str, id: &str, name: &str, created_at: i64, tracks: &[Track], changed_at: i64) -> Result<bool, String> {
        let shared: Vec<Track> = tracks.iter().map(|t| Track { cover: shared_cover(&t.cover).to_owned(), ..t.clone() }).collect();
        let row = json!({
            "id": id, "name": cut(name, 300), "tracks": shared, "created_at": created_at,
            "deleted": false, "changed_at": changed_at,
        });
        match self.post(token, "playlists", "user_id,id", "merge-duplicates", &[row]).await? {
            // Contrainte de la table non respectée, ou quota atteint.
            400 | 413 | 422 => Ok(false),
            code => accepted("playlists", code).map(|_| true),
        }
    }

    fn write_remote(&self, r: &Value, pid: Option<i64>, state: &mut State) -> Result<(), String> {
        let name = string(r, "name");
        let tracks = tracks_of(r);
        let pid = self.library.write_playlist(pid, &name, number(r, "created_at"), &tracks).map_err(text)?;
        state.playlists.insert(string(r, "id"), Linked { pid, signature: signature(&name, &tracks), changed_at: number(r, "changed_at") });
        Ok(())
    }

    // ---- requêtes ----

    async fn get(&self, token: &str, table: &str, query: &[(&str, String)]) -> Result<Vec<Value>, String> {
        let res = self.http.get(format!("{}/{table}", self.rest)).header("apikey", &self.key).bearer_auth(token).query(query).send().await.map_err(offline)?;
        if !res.status().is_success() {
            return Err(format!("Le serveur a refusé la synchro ({table}, erreur {})", res.status().as_u16()));
        }
        res.json().await.map_err(offline)
    }

    async fn get_all(&self, token: &str, table: &str, order: &str) -> Result<Vec<Value>, String> {
        let mut all = vec![];
        loop {
            let query = [("select", "*".to_string()), ("order", order.to_string()), ("limit", PAGE.to_string()), ("offset", all.len().to_string())];
            let page = self.get(token, table, &query).await?;
            let full = page.len() == PAGE;
            all.extend(page);
            if !full {
                return Ok(all);
            }
        }
    }

    /// Efface toutes les lignes du compte dans `table` (le filtre est exigé par le serveur, la sécurité des lignes
    /// limite de toute façon au compte connecté).
    async fn delete_all(&self, token: &str, table: &str, user: &str) -> Result<(), String> {
        let res = self
            .http
            .delete(format!("{}/{table}", self.rest))
            .query(&[("user_id", format!("eq.{user}"))])
            .header("apikey", &self.key)
            .bearer_auth(token)
            .send()
            .await
            .map_err(offline)?;
        if !res.status().is_success() {
            return Err(format!("Le serveur a refusé l'effacement ({table}, erreur {})", res.status().as_u16()));
        }
        Ok(())
    }

    async fn upsert(&self, token: &str, table: &str, conflict: &str, resolution: &str, rows: &[Value]) -> Result<(), String> {
        for chunk in rows.chunks(CHUNK) {
            accepted(table, self.post(token, table, conflict, resolution, chunk).await?)?;
        }
        Ok(())
    }

    /// Envoie des lignes et rend le code de réponse du serveur.
    async fn post(&self, token: &str, table: &str, conflict: &str, resolution: &str, rows: &[Value]) -> Result<u16, String> {
        let res = self
            .http
            .post(format!("{}/{table}", self.rest))
            .query(&[("on_conflict", conflict)])
            .header("apikey", &self.key)
            .header("Prefer", format!("resolution={resolution},return=minimal"))
            .bearer_auth(token)
            .json(rows)
            .send()
            .await
            .map_err(offline)?;
        Ok(res.status().as_u16())
    }
}

fn accepted(table: &str, code: u16) -> Result<(), String> {
    if (200..300).contains(&code) { Ok(()) } else { Err(format!("Le serveur a refusé la synchro ({table}, erreur {code})")) }
}

fn offline(_: reqwest::Error) -> String {
    "Serveur injoignable. Vérifie ta connexion.".into()
}

fn text<E: std::fmt::Display>(e: E) -> String {
    e.to_string()
}

fn now_ms() -> i64 {
    unison_core::session_logic::system_now()
}

fn cut(s: &str, max: usize) -> String {
    s.chars().take(max).collect()
}

fn string(v: &Value, key: &str) -> String {
    v[key].as_str().unwrap_or_default().to_owned()
}

fn number(v: &Value, key: &str) -> i64 {
    v[key].as_i64().unwrap_or(0)
}

fn flag(v: &Value, key: &str) -> bool {
    v[key].as_bool().unwrap_or(false)
}

fn track_of(v: &Value, id: &str, duration: &str) -> Track {
    Track {
        id: string(v, id),
        title: string(v, "title"),
        artist: string(v, "artist"),
        album: string(v, "album"),
        cover: string(v, "cover"),
        duration_ms: number(v, duration),
        explicit: flag(v, "explicit"),
    }
}

/// Les titres d'une playlist du serveur ; une entrée illisible est ignorée.
fn tracks_of(row: &Value) -> Vec<Track> {
    row["tracks"].as_array().map(|a| a.iter().filter_map(|t| serde_json::from_value(t.clone()).ok()).collect()).unwrap_or_default()
}

/// Le titre tel qu'il est enregistré pour la reprise : la base limite sa taille.
fn short(t: &Track) -> Track {
    Track { title: cut(&t.title, 300), artist: cut(&t.artist, 300), album: cut(&t.album, 300), cover: cut(shared_cover(&t.cover), 600), ..t.clone() }
}

/// Ce qui fait qu'une playlist a changé : son nom, ses titres et leur ordre.
fn signature(name: &str, tracks: &[Track]) -> String {
    let mut s = cut(name, 300);
    for t in tracks {
        s.push('\n');
        s.push_str(&t.id);
    }
    s
}

fn new_uuid() -> String {
    use rand::Rng;
    let n: u128 = rand::rng().random();
    let n = (n & !(0xf << 76) & !(0x3 << 62)) | (0x4 << 76) | (0x2 << 62);
    let h = format!("{n:032x}");
    format!("{}-{}-{}-{}-{}", &h[..8], &h[8..12], &h[12..16], &h[16..20], &h[20..])
}
