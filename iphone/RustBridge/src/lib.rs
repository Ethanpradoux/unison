#[path = "../../../pc/src-tauri/src/downloads.rs"]
mod downloads;
mod social;
use serde_json::{Value, json};
use std::{
    ffi::{CStr, CString, c_char},
    path::PathBuf,
    sync::{
        Arc, Mutex, OnceLock,
        atomic::{AtomicBool, Ordering},
    },
};
use unison_core::{
    model::{Member, Track},
    session_logic::system_now,
    sleep_timer::SleepTimer,
};
use unison_library::Library;
use unison_net::{innertube::SearchFilter, lyrics::LyricsRepository};
use unison_session::{Config, Controller};

#[derive(serde::Serialize, serde::Deserialize, Clone)]
struct Source {
    id: String,
    name: String,
    base: String,
}
type Sources = Arc<Mutex<Vec<Source>>>;
struct State {
    remote: Arc<unison_sync::remote::Remote>,
    phone: Arc<social::Phone>,
    sources: Sources,
    jobs: tokio::sync::Mutex<std::collections::HashMap<String, tokio::task::JoinHandle<()>>>,
    local: Arc<unison_library::local::LocalMusic>,
    account: Arc<unison_net::account::Account>,
    sync: unison_sync::Syncer,
    c: Controller,
    db: Arc<Library>,
    files: downloads::Manager,
    lyrics: LyricsRepository,
}
static ERROR: Mutex<Option<String>> = Mutex::new(None);
static CHANGED: AtomicBool = AtomicBool::new(true);
static STATE: OnceLock<State> = OnceLock::new();
type ResultValue = Result<Value, Box<dyn std::error::Error>>;

async fn request(v: Value) -> ResultValue {
    let op = v["op"].as_str().ok_or("op")?;
    let arg = v["arg"].as_str().unwrap_or_default();
    let pid = v["pid"].as_i64().unwrap_or_default();
    let track = || serde_json::from_value::<Track>(v["track"].clone());
    if op == "init" {
        let dir = PathBuf::from(arg);
        std::fs::create_dir_all(&dir)?;
        let db = Arc::new(Library::open(&dir.join("library.db"))?);
        let files = downloads::Manager::new(dir.join("downloads"));
        let saved = std::fs::read(dir.join("sources.json")).unwrap_or_default();
        let sources: Sources = Arc::new(Mutex::new(
            serde_json::from_slice(&saved).unwrap_or_default(),
        ));
        let lookup = sources.clone();
        for row in db.downloads()? {
            if row.state < 2 {
                db.upsert_download(&row.track, 2, row.bytes, row.total_bytes, row.itag)?;
            }
        }
        let c = Controller::start(
            Config {
                sources: Arc::new(move |id| {
                    lookup
                        .lock()
                        .unwrap()
                        .iter()
                        .find(|x| x.id == id)
                        .map(|x| x.base.clone())
                }),
                me: Member {
                    id: v["id"].as_str().ok_or("id")?.into(),
                    name: "iPhone".into(),
                    color: 0x786aff,
                    is_host: true,
                },
                yt_dlp: String::new(),
                downloads_dir: Some(files.dir.clone()),
                sink: if cfg!(test) {
                    unison_audio::Sink::Discard { rate: 48000 }
                } else {
                    unison_audio::Sink::Device
                },
            },
            db.clone(),
            Arc::new(|event| match event {
                unison_session::UiEvent::Error { message } => {
                    *ERROR.lock().unwrap() = Some(message)
                }
                unison_session::UiEvent::State { .. } => CHANGED.store(true, Ordering::Release),
                _ => {}
            }),
            tokio::runtime::Handle::current(),
        )?;
        let local = Arc::new(unison_library::local::LocalMusic::open(
            dir.join("local.json"),
            dir.join("covers"),
        ));
        let folder = dir.join("Music");
        std::fs::create_dir_all(&folder)?;
        local.add_folder(folder)?;
        let lookup = local.clone();
        c.set_local_files(Arc::new(move |id, alt| match alt {
            None => lookup.path_of(id),
            Some(t) => lookup
                .with_visible(|tracks| unison_net::matcher::alternate_ids(t, tracks))
                .into_iter()
                .find_map(|id| lookup.path_of(&id)),
        }));
        let account = Arc::new(unison_net::account::Account::new(dir.join("account.json")));
        let sync = unison_sync::Syncer::new(
            account.clone(),
            db.clone(),
            dir.join("sync.json"),
            c.me().id,
        );
        let lyrics = LyricsRepository::new(c.yt.http().clone());
        let remote = Arc::new(unison_sync::remote::Remote::new(
            account.clone(),
            &c.me().id,
            "iPhone",
        ));
        let phone = Arc::new(social::Phone { ctl: c.clone() });
        STATE
            .set(State {
                remote: remote.clone(),
                phone: phone.clone(),
                sources,
                jobs: Default::default(),
                local,
                account,
                sync,
                c,
                db,
                files,
                lyrics,
            })
            .map_err(|_| "Déjà initialisé")?;
        if !cfg!(test) {
            tokio::spawn(async move { remote.run(phone).await });
            tokio::spawn(social::automatic());
        }
        return Ok(json!(true));
    }
    let State {
        remote,
        phone,
        sources,
        jobs,
        local,
        account,
        sync,
        c,
        db,
        files,
        lyrics,
    } = STATE.get().ok_or("Initialisation en cours")?;
    if matches!(op, "join" | "host" | "blind" | "logout") {
        remote.release(phone.as_ref());
    }
    let position_only = op == "tick" && !CHANGED.swap(false, Ordering::AcqRel);
    Ok(match op {
        "blend" => {
            let songs: Vec<Track> = serde_json::from_value(v["songs"].clone())?;
            let id = db.write_playlist(None, "Unison Blend", system_now(), &songs)?;
            remote.changed.notify_one();
            json!(id)
        }
        "quiz" => social::quiz(arg, v.get("card"))?,
        "removePending" => {
            // Sans « uids », toute la file.
            let uids: Option<Vec<String>> = serde_json::from_value(v["uids"].clone())?;
            if remote.target().is_some() {
                use unison_core::protocol::Cmd;
                let cmds = match uids {
                    None => vec![Cmd::Clear],
                    Some(uids) => uids.into_iter().map(|uid| Cmd::Remove { uid }).collect(),
                };
                for cmd in cmds {
                    social::route(remote, c, cmd)?;
                }
                Value::Null
            } else {
                json!(c.remove_pending(uids))
            }
        }
        "matches" => json!(unison_core::blind::matches(
            v["input"].as_str().unwrap_or_default(),
            v["title"].as_str().unwrap_or_default()
        )),
        "undoRemoval" => json!(remote.target().is_none() && c.undo_removal(pid)),
        "autoResume" => {
            use unison_sync::remote::{Action, Player};
            let mut active = remote.devices().into_iter().filter(|d| d.playing);
            if !phone.mine() || c.snapshot().anchor.playing || remote.target().is_some() {
                json!(true)
            } else if let Some(device) = active.next() {
                if active.next().is_none() && device.pickable
                    && let Some(track) = device.track
                    && !unison_library::local::is_local(&track.id) && !track.id.starts_with("blind:") {
                    remote.send(&device.id, Action::Pause);
                    c.play_at(track, device.position_ms);
                }
                json!(true)
            } else {
                json!(false)
            }
        }
        "reopenAudio" => {
            c.engine.reopen_output();
            json!(true)
        }
        "devices" => json!({"target":remote.target(),"devices":remote.devices()}),
        "choose" => {
            if !arg.is_empty() && !remote.devices().iter().any(|d| d.id == arg && d.pickable) {
                return Err("Appareil indisponible".into());
            }
            remote.choose((!arg.is_empty()).then_some(arg), phone.as_ref());
            CHANGED.store(true, Ordering::Release);
            json!(true)
        }
        "auto" => {
            social::AUTO.store(pid == 1, Ordering::Release);
            remote.changed.notify_one();
            json!(true)
        }
        "tick" if position_only && remote.target().is_some() => {
            let position = remote
                .mirrored()
                .map(|s| s.anchor.position_at(system_now()).max(0))
                .unwrap_or_default();
            json!({"position":position,"refresh":social::REFRESH.swap(false,Ordering::AcqRel)})
        }
        "tick" if position_only => {
            let (anchor, _) = c.anchor();
            let position = c
                .current_position()
                .filter(|(uid, _)| anchor.item.as_ref().is_some_and(|item| item.uid == *uid))
                .map(|(_, ms)| ms)
                .unwrap_or_else(|| anchor.position_at(c.host_now()));
            json!({"position":position.max(0),"refresh":social::REFRESH.swap(false,Ordering::AcqRel),"message":ERROR.lock().unwrap().take()})
        }
        "tick" | "state" => {
            let (s, now) = if remote.target().is_some() {
                (remote.mirrored().unwrap_or_default(), system_now())
            } else {
                (c.snapshot_for_ui(), c.host_now())
            };
            json!({"remote":remote.target(),"item":s.anchor.item,"playing":s.anchor.playing,"position":s.anchor.position_at(now).max(0),"queue":s.queue,"shuffle":s.shuffle,"mode":s.repeat,"shared":s.shared(),"members":s.members,"blind":s.blind,"autoplay":s.autoplay})
        }
        "cmd" => social::route(remote, c, serde_json::from_value(v)?)?,
        "manifest" => {
            let base = unison_net::addon::check_base(arg)?;
            let info = unison_net::addon::AddonClient::new(c.yt.http().clone())
                .manifest(&base)
                .await?;
            if info.id == unison_net::saavn::ID {
                return Err("Source déjà intégrée".into());
            }
            json!(Source {
                id: info.id,
                name: info.name,
                base
            })
        }
        "sources" => json!(*sources.lock().unwrap()),
        "register" | "unregister" => {
            let mut list = sources.lock().unwrap();
            let mut next = list.clone();
            next.retain(|x| x.id != arg);
            if op == "register" {
                let item: Source = serde_json::from_value(v["item"].clone())?;
                unison_net::addon::check_base(&item.base)?;
                next.push(item);
            }
            std::fs::write(
                files.dir.parent().unwrap().join("sources.json"),
                serde_json::to_vec(&next)?,
            )?;
            *list = next;
            json!(*list)
        }
        "addon" => {
            let source = sources
                .lock()
                .unwrap()
                .iter()
                .find(|x| Some(x.id.as_str()) == v["id"].as_str())
                .cloned()
                .ok_or("Source inconnue")?;
            json!(
                unison_net::addon::AddonClient::new(c.yt.http().clone())
                    .search(&source.base, &source.id, arg)
                    .await?
            )
        }
        "related" => json!(c.yt.related(arg).await?),
        "home" => json!(c.yt.home().await?),
        "search" => json!(
            c.yt.search(
                arg,
                match pid {
                    1 => SearchFilter::Albums,
                    2 => SearchFilter::Artists,
                    3 => SearchFilter::Playlists,
                    _ => SearchFilter::Songs,
                }
            )
            .await?
        ),
        "artist" => json!(c.yt.artist(arg).await?.sections),
        "collection" => {
            let page = c.yt.collection(arg).await?;
            json!({"title": page.title, "isAlbum": page.is_album, "tracks": page.tracks})
        }
        "lyrics" => {
            let t = track()?;
            if t.id.contains('/') {
                return Err("Identifiant invalide".into());
            }
            let path = files.dir.join(format!("{}.lyrics", t.id));
            if let Ok(bytes) = std::fs::read(&path) {
                if let Ok(data) = serde_json::from_slice(&bytes) {
                    return Ok(data);
                }
            }
            let found = lyrics.lyrics_for(&t).await;
            if found.is_some() && files.path(&t.id).exists() {
                let _ = std::fs::write(path, serde_json::to_vec(&found)?);
            }
            json!(found)
        }
        "library" => {
            json!({"local":local.view().tracks,"saved":db.saved()?,"favorites":db.favorites()?,"lists":db.playlists()?,"history":db.history(100)?,"files":db.downloads()?})
        }
        "save" => {
            db.save(&serde_json::from_value(v["item"].clone())?)?;
            json!(true)
        }
        "unsave" => {
            db.unsave(arg)?;
            json!(true)
        }
        "scan" => {
            local.scan();
            json!(true)
        }
        "searchLocal" => json!(db.search_tracks(arg, 250)?),
        "clearHistory" => {
            db.clear_history()?;
            // Effacé du compte aussi : tout de suite si la synchro est automatique, sinon à la prochaine.
            sync.mark_plays_forgotten().await?;
            remote.changed.notify_one();
            json!(true)
        }
        "rename" => {
            db.rename_playlist(pid, arg)?;
            json!(true)
        }
        "dropList" => {
            db.delete_playlist(pid)?;
            json!(true)
        }
        "removeRow" => {
            db.remove_playlist_track(pid)?;
            json!(true)
        }
        "moveRow" => {
            db.move_playlist_track(pid, v["to"].as_u64().ok_or("Position")? as usize)?;
            json!(true)
        }
        "wrap" => json!(db.play_events()?),
        "keep" => {
            unison_session::together::keep_queue(c)?;
            json!(true)
        }
        "bass" => {
            c.set_bass(pid.clamp(0, 5) as usize);
            json!(true)
        }
        "source" => {
            c.set_saavn(pid == 1, v["lite"].as_bool().unwrap_or(false));
            json!(true)
        }
        "saavn" => json!(c.saavn.search(arg).await?),
        "radio" => json!(c.yt.radio(arg).await?),
        "suggest" => json!(c.yt.suggestions(arg).await?),
        "email" => json!(account.email().await.unwrap_or_default()),
        "login" | "signup" => {
            let password = v["password"].as_str().ok_or("Mot de passe")?;
            let result = if op == "signup" {
                account.sign_up(arg, password).await?
            } else {
                account.sign_in(arg, password).await?
            };
            json!(matches!(result, unison_net::account::Outcome::SignedIn))
        }
        "logout" => {
            social::AUTO.store(false, Ordering::Release);
            remote.leave();
            account.sign_out().await;
            json!(true)
        }
        "sync" => {
            let report = sync.run().await?;
            if report.sent {
                remote.announce_changed()
            }
            if report.other_account {
                return Err(
                    "Bibliothèque liée à un autre compte. Synchronisation suspendue.".into(),
                );
            }
            json!(report)
        }
        "blind" => {
            c.blind_start()?;
            json!(true)
        }
        "clip" => json!(c.blind_clip(track()?, pid)?),
        "endBlind" => {
            c.blind_end();
            json!(true)
        }
        "sharedBlind" => {
            c.shared_blind_start(
                serde_json::from_value(v["config"].clone())?,
                serde_json::from_value(v["rounds"].clone())?,
            )?;
            json!(true)
        }
        "endShared" => {
            c.shared_blind_end();
            json!(true)
        }
        "csv" => {
            use unison_core::csv_import::{parse, score};
            use unison_net::parser::YtItem;
            let entries = parse(arg);
            if entries.is_empty() {
                return Err("Aucun titre dans le CSV".into());
            }
            let mut found = vec![];
            let mut missing = vec![];
            for row in entries {
                let query = format!("{} {}", row.title, row.artist);
                let best =
                    c.yt.search(&query, SearchFilter::Songs)
                        .await?
                        .into_iter()
                        .filter_map(|item| match item {
                            YtItem::Song(t) => Some((score(&row, &t.title, &t.artist), t)),
                            _ => None,
                        })
                        .filter(|(s, _)| *s >= 60)
                        .max_by_key(|(s, _)| *s);
                if let Some((_, t)) = best {
                    found.push(t)
                } else {
                    missing.push(query)
                }
            }
            if pid > 0 {
                db.append_to_playlist(pid, &found)?;
            } else {
                db.add_favorites(&found)?;
            }
            json!({"count":found.len(),"missing":missing})
        }
        "favorite" => json!(db.toggle_favorite(&track()?)?),
        "create" => json!(db.create_playlist(arg)?),
        "appendMany" => {
            let tracks: Vec<Track> = serde_json::from_value(v["tracks"].clone())?;
            let target = v["pid"].as_i64().ok_or("Playlist manquante")?;
            json!(db.append_to_playlist(target, &tracks)?)
        }
        "append" => json!(db.append_to_playlist(pid, &[track()?])?),
        "playlist" => json!(db.playlist_tracks(pid)?),
        "download" | "delete" | "pauseFile" => {
            let t = track()?;
            if t.id.is_empty() || t.id.contains('/') {
                return Err("Identifiant invalide".into());
            }
            let mut active = jobs.lock().await;
            active.retain(|_, task| !task.is_finished());
            if let Some(task) = active.remove(&t.id) {
                if op == "download" {
                    active.insert(t.id, task);
                    return Ok(json!(true));
                }
                task.abort();
                let _ = task.await;
            }
            if op == "pauseFile" {
                if !files.path(&t.id).exists() {
                    db.upsert_download(&t, 2, 0, 0, 0)?;
                }
            } else if op == "delete" {
                let _ = std::fs::remove_file(files.dir.join(format!("{}.lyrics", t.id)));
                files.remove(&t.id);
                db.delete_download(&t.id)?
            } else {
                if t.id.starts_with("local:")
                    || (t.id.starts_with("src:") && !t.id.starts_with("src:saavn::"))
                {
                    return Err("Téléchargement indisponible pour cette source".into());
                }
                let id = t.id.clone();
                let progress_db = db.clone();
                let song = t.clone();
                let http = c.yt.http().clone();
                let folder = files.dir.clone();
                files.enqueue(
                    |task| {
                        active.insert(id, tokio::spawn(task));
                    },
                    move |p| {
                        if p.state == 1 && p.bytes > 0 {
                            let _ = progress_db.upsert_download(&song, 1, p.bytes, p.total, 140);
                        }
                        if p.state == 3 {
                            let path = folder.join(format!("{}.lyrics", song.id));
                            let t = song.clone();
                            let repo = LyricsRepository::new(http.clone());
                            tokio::spawn(async move {
                                if let Some(data) = repo.lyrics_for(&t).await {
                                    if path.with_extension("m4a").exists() {
                                        let _ = std::fs::write(
                                            path,
                                            serde_json::to_vec(&data).unwrap_or_default(),
                                        );
                                    }
                                }
                            });
                        }
                    },
                    db.clone(),
                    c.resolver.clone(),
                    (c.saavn.clone(), c.saavn_kbps()),
                    c.yt.clone(),
                    c.yt.http().clone(),
                    t,
                );
            }
            json!(true)
        }
        "host" => json!(unison_session::host_start(c).await?.to_uri()),
        "join" => {
            unison_session::join(c, arg).await?;
            json!(true)
        }
        "leave" => {
            unison_session::leave(c);
            json!(true)
        }
        "timer" => {
            if pid == 0 {
                c.cancel_sleep_timer()
            } else {
                c.set_sleep_timer(if pid < 0 {
                    SleepTimer::TrackEnd
                } else {
                    SleepTimer::in_minutes(pid as u32, system_now())
                });
            }
            json!(true)
        }
        _ => return Err("Commande inconnue".into()),
    })
}

/// # Safety
/// Input must be a live nul-terminated string for the duration of this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn unison_call(input: *const c_char) -> *mut c_char {
    static RT: OnceLock<tokio::runtime::Runtime> = OnceLock::new();
    let output = std::panic::catch_unwind(|| {
        let v =
            serde_json::from_slice(unsafe { CStr::from_ptr(input) }.to_bytes()).unwrap_or_default();
        RT.get_or_init(|| tokio::runtime::Runtime::new().unwrap())
            .block_on(request(v))
            .unwrap_or_else(|e| json!({"error":e.to_string()}))
    })
    .unwrap_or_else(|_| json!({"error":"Erreur du moteur"}));
    CString::new(output.to_string()).unwrap().into_raw()
}
/// # Safety
/// Pass a pointer returned by unison_call exactly once.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn unison_free(p: *mut c_char) {
    drop(unsafe { CString::from_raw(p) })
}

#[test]
fn swift_contract() {
    fn call(value: Value) -> Value {
        let input = CString::new(value.to_string()).unwrap();
        unsafe {
            let ptr = unison_call(input.as_ptr());
            let output: Value = serde_json::from_slice(CStr::from_ptr(ptr).to_bytes()).unwrap();
            unison_free(ptr);
            assert!(output.get("error").is_none(), "{output}");
            output
        }
    }
    let dir = std::env::temp_dir().join(format!("unison-ios-{}", system_now()));
    call(json!({"op":"init","id":"test","arg":dir}));
    let song = json!({"id":"abc","title":"Été","artist":"Unison","durationMs":1000,"cover":""});
    call(json!({"op":"favorite","track":song}));
    let pid = call(json!({"op":"create","arg":"Test"}));
    call(json!({"op":"append","pid":pid,"track":song}));
    assert_eq!(
        call(json!({"op":"playlist","pid":pid}))[0]["track"]["title"],
        "Été"
    );
    assert_eq!(call(json!({"op":"library"}))["favorites"][0]["id"], "abc");
    call(json!({"op":"cmd","t":"shuffle","on":true}));
    assert_eq!(call(json!({"op":"state"}))["shuffle"], true);
    call(json!({"op":"rename","pid":pid,"arg":"Jazz"}));
    assert_eq!(call(json!({"op":"library"}))["lists"][0]["name"], "Jazz");
    let mut second = song.clone();
    second["id"] = json!("second");
    let mut third = song.clone();
    third["id"] = json!("third");
    let album = json!({"op":"appendMany","pid":pid,"tracks":[third,song,second,third]});
    assert_eq!(call(album.clone()), 2);
    assert_eq!(call(album), 0);
    let rows = call(json!({"op":"playlist","pid":pid}));
    let rows = rows.as_array().unwrap();
    let ids: Vec<_> = rows
        .iter()
        .map(|r| r["track"]["id"].as_str().unwrap())
        .collect();
    assert_eq!(ids, ["abc", "third", "second"]);
    for row in &rows[1..] {
        call(json!({"op":"removeRow","pid":row["rowId"]}));
    }
    let row = call(json!({"op":"playlist","pid":pid}))[0]["rowId"].clone();
    call(json!({"op":"removeRow","pid":row}));
    assert_eq!(call(json!({"op":"playlist","pid":pid})), json!([]));
    call(json!({"op":"dropList","pid":pid}));
    assert_eq!(call(json!({"op":"library"}))["lists"], json!([]));
    assert_eq!(
        call(json!({"op":"searchLocal","arg":"Unison"}))[0]["id"],
        "abc"
    );
    let saved = call(json!({"op":"blend","songs":[song]}));
    assert_eq!(
        call(json!({"op":"playlist","pid":saved}))[0]["track"]["id"],
        "abc"
    );
    assert_eq!(call(json!({"op":"devices"}))["target"], Value::Null);
    call(json!({"op":"choose","arg":""}));
    assert!(call(json!({"op":"tick"})).get("playing").is_some());
    call(json!({"op":"scan"}));
    assert_eq!(call(json!({"op":"sources"})), json!([]));
    assert_eq!(call(json!({"op":"email"})), "");
    call(json!({"op":"blind"}));
    call(json!({"op":"endBlind"}));
    assert_eq!(call(json!({"op":"wrap"})), json!([]));
}
