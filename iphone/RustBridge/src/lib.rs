#[path = "../../../pc/src-tauri/src/downloads.rs"]
mod downloads;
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

struct State {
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
        let c = Controller::start(
            Config {
                sources: Arc::new(|_| None),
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
        STATE
            .set(State {
                local,
                account,
                sync,
                c,
                db,
                files,
                lyrics,
            })
            .map_err(|_| "Déjà initialisé")?;
        return Ok(json!(true));
    }
    let State {
        local,
        account,
        sync,
        c,
        db,
        files,
        lyrics,
    } = STATE.get().ok_or("Initialisation en cours")?;
    Ok(match op {
        "tick" if !CHANGED.swap(false, Ordering::AcqRel) => {
            let (anchor, _) = c.anchor();
            let position = c
                .current_position()
                .filter(|(uid, _)| anchor.item.as_ref().is_some_and(|item| item.uid == *uid))
                .map(|(_, ms)| ms)
                .unwrap_or_else(|| anchor.position_at(c.host_now()));
            json!({"position":position.max(0),"message":ERROR.lock().unwrap().take()})
        }
        "tick" | "state" => {
            let s = c.snapshot_for_ui();
            json!({"item":s.anchor.item,"playing":s.anchor.playing,"position":s.anchor.position_at(c.host_now()).max(0),"queue":s.queue,"shuffle":s.shuffle,"mode":s.repeat,"shared":s.shared(),"members":s.members,"blind":s.blind,"autoplay":s.autoplay})
        }
        "cmd" => {
            c.dispatch(serde_json::from_value(v)?);
            json!(true)
        }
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
        "collection" => json!(c.yt.collection(arg).await?.tracks),
        "lyrics" => json!(lyrics.lyrics_for(&track()?).await),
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
            account.sign_out().await;
            json!(true)
        }
        "sync" => {
            let report = sync.run().await?;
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
        "append" => json!(db.append_to_playlist(pid, &[track()?])?),
        "playlist" => json!(db.playlist_tracks(pid)?),
        "download" | "delete" => {
            let t = track()?;
            if t.id.is_empty() || t.id.contains('/') {
                return Err("Identifiant invalide".into());
            }
            if op == "delete" {
                files.remove(&t.id);
                db.delete_download(&t.id)?
            } else {
                files.enqueue(
                    |task| {
                        tokio::spawn(task);
                    },
                    |_| {},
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
}
