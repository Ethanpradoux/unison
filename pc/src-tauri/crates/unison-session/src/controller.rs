//! Contrôleur de lecture : applique les commandes à la session, cale le moteur audio sur l'ancre,
//! enchaîne les titres sans coupure et prolonge la file avec la radio.
use serde::Serialize;
use std::collections::{HashMap, HashSet};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{mpsc, Arc, Mutex};
use unison_audio::source::{Link, Renew};
use unison_audio::{Engine, Event as AudioEvent, FileSource, HttpSource, Opener, Sink};
use unison_core::blind;
use unison_core::clock_sync::ClockSync;
use unison_core::frecency::{self, PlayContext};
use unison_core::gapless;
use unison_core::model::*;
use unison_core::protocol::Cmd;
use unison_core::session_logic::{system_now, SessionLogic};
use unison_core::sleep_timer::SleepTimer;
use unison_core::sync_policy::{self, SyncAction};
use unison_library::Library;
use unison_net::innertube::InnerTube;
use unison_net::resolve::Resolver;
use unison_net::saavn::{self, Saavn};

#[derive(Debug, Clone, Serialize)]
#[serde(tag = "type", rename_all = "camelCase")]
pub enum UiEvent {
    State { snapshot: SessionSnapshot },
    #[serde(rename_all = "camelCase")]
    Position { uid: Option<String>, position_ms: i64, playing: bool, loading: bool },
    Error { message: String },
    Together { status: crate::together::Status },
    Sleep { timer: Option<SleepStatus> },
}

/// Minuteur armé : `ends_at_ms` est l'heure d'arrêt, ou `None` pour « à la fin du titre en cours ».
#[derive(Debug, Clone, Copy, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct SleepStatus {
    pub ends_at_ms: Option<i64>,
}

impl From<SleepTimer> for SleepStatus {
    fn from(t: SleepTimer) -> Self {
        Self { ends_at_ms: t.ends_at_ms() }
    }
}

pub type UiSink = Arc<dyn Fn(UiEvent) + Send + Sync>;

/// Rôle dans la session : seul, hôte ou invité. L'hôte et le solo appliquent la logique ; l'invité relaie.
pub enum Role {
    Solo,
    Host,
    Guest,
}

/// Le titre en cours, tant qu'il n'est pas compté comme écouté.
struct Listen {
    uid: String,
    track: Track,
    ctx: Option<PlayContext>,
    radio: bool,
    started_at: i64,
    /// Musique réellement entendue, sans les pauses ni les sauts.
    heard_ms: i64,
    /// Dernière position vue.
    at: i64,
    in_history: bool,
    in_wrapped: bool,
}

/// À noter : entré dans l'historique (deux secondes entendues), ou assez écouté pour le Wrapped.
enum Heard {
    Played(Track, Option<PlayContext>, bool),
    Listened(Track, i64),
}

/// Une avance plus grande entre deux relevés (25 ms) est un saut, pas de la musique entendue.
const MAX_STEP_MS: i64 = 1_000;

/// Écart au-delà duquel un changement d'ancre est un saut demandé, pas l'imprécision d'une pause.
const SEEK_TOLERANCE_MS: i64 = 50;

/// Attente avant de redemander la radio après un échec (connexion coupée).
const RADIO_RETRY: std::time::Duration = std::time::Duration::from_secs(10);

/// Temps accordé à JioSaavn avant de lire le titre sur YouTube Music.
const SAAVN_BUDGET: std::time::Duration = std::time::Duration::from_secs(6);

/// Réglages de JioSaavn, lus par le moteur audio à chaque titre ouvert.
#[derive(Default)]
pub struct SaavnPrefs {
    /// Lire les titres depuis JioSaavn quand il les a.
    preferred: AtomicBool,
    data_saver: AtomicBool,
    /// En écoute partagée, tout le monde doit jouer le même enregistrement : pas de substitution.
    shared: AtomicBool,
}

impl SaavnPrefs {
    fn kbps(&self) -> u32 {
        if self.data_saver.load(Ordering::Relaxed) { saavn::LOW_KBPS } else { saavn::BEST_KBPS }
    }

    fn substitute(&self) -> bool {
        let on = |b: &AtomicBool| b.load(Ordering::Relaxed);
        on(&self.preferred) && !on(&self.data_saver) && !on(&self.shared)
    }
}

/// Le même titre sur YouTube Music, d'après son nom, son artiste et sa durée : le secours d'une source en échec,
/// pour la lecture comme pour les téléchargements.
pub async fn youtube_match(yt: &InnerTube, t: &Track) -> Result<String, String> {
    youtube_find(yt, t).await?.ok_or_else(|| "Titre introuvable sur YouTube Music".to_string())
}

/// Comme [`youtube_match`], en distinguant un titre absent (`None`) d'une recherche en échec.
async fn youtube_find(yt: &InnerTube, t: &Track) -> Result<Option<String>, String> {
    let en = unison_core::csv_import::Entry { title: t.title.clone(), artist: t.artist.clone() };
    let hits = yt.search(&format!("{} {}", t.title, t.artist), unison_net::innertube::SearchFilter::Songs).await.map_err(|e| e.to_string())?;
    let songs = hits
        .into_iter()
        .filter_map(|i| if let unison_net::parser::YtItem::Song(x) = i { Some(x) } else { None })
        .filter(|x| t.duration_ms <= 0 || x.duration_ms <= 0 || (x.duration_ms - t.duration_ms).abs() <= 8_000);
    Ok(unison_net::matcher::best_entry(&en, songs).map(|x| x.id))
}

pub struct State {
    pub snap: SessionSnapshot,
    pub role: Role,
    pub me: Member,
    pub clock: ClockSync,
    tokens: HashMap<u64, String>,
    next_token: u64,
    cur: Option<(u64, String)>,
    preloaded: Option<(u64, String)>,
    failed_preload: HashSet<String>,
    retried: HashSet<u64>,
    nudging: bool,
    last_anchor: (i64, i64, bool),
    /// Dernière position envoyée à l'interface : à l'arrêt, elle n'est redite que si elle change.
    last_position: Option<(Option<String>, i64, bool, bool)>,
    radio_for: Option<String>,
    loading: bool,
    /// Position de départ du titre en chargement : le moteur n'en donne pas encore.
    start_ms: i64,
    ctx: Option<PlayContext>,
    listen: Option<Listen>,
    bass: usize,
    /// Pendant un blind test : ce qui jouait avant, en pause, à retrouver à la fin.
    blind: Option<SessionSnapshot>,
    /// Dernier retrait annulable : l'état juste après, puis la file et son ordre d'avant.
    undo: Option<(SessionSnapshot, Vec<QueueItem>, Vec<String>)>,
    /// Volume choisi par l'utilisateur, avant la baisse du minuteur de sommeil.
    volume: f32,
    sleep: Option<SleepTimer>,
    /// Baisse du minuteur appliquée en dernier : le volume n'est redonné au moteur que quand elle change.
    sleep_gain: f32,
}

/// Vrai si, depuis `after`, la file n'a reçu que des titres de la radio automatique.
fn only_radio_since(after: &SessionSnapshot, now: &SessionSnapshot) -> bool {
    let current = |s: &SessionSnapshot| s.anchor.item.as_ref().map(|i| i.uid.clone());
    let kept: HashSet<&str> = after.queue.iter().map(|q| q.uid.as_str()).collect();
    after.session_id == now.session_id && after.shuffle == now.shuffle && current(after) == current(now)
        && now.queue.iter().filter(|q| q.added_by != AUTO || kept.contains(q.uid.as_str())).map(|q| &q.uid)
            .eq(after.queue.iter().map(|q| &q.uid))
}

#[derive(Clone)]
pub struct Controller {
    pub st: Arc<Mutex<State>>,
    pub engine: Arc<Engine>,
    pub logic: Arc<SessionLogic>,
    pub ui: UiSink,
    pub yt: InnerTube,
    pub resolver: Resolver,
    local_files: Arc<std::sync::OnceLock<LocalLookup>>,
    pub saavn: Saavn,
    saavn_prefs: Arc<SaavnPrefs>,
    pub lib: Arc<Library>,
    pub rt: tokio::runtime::Handle,
    meta: Arc<Mutex<HashMap<String, Track>>>,
    pub net: Arc<Mutex<Option<crate::together::Link>>>,
}

/// Adresse de base d'une source importée, d'après son identifiant.
pub type SourceLookup = Arc<dyn Fn(&str) -> Option<String> + Send + Sync>;

/// Chemin du fichier d'un titre local, s'il est sur cet ordinateur.
pub type LocalLookup = Arc<dyn Fn(&str, Option<&Track>) -> Option<std::path::PathBuf> + Send + Sync>;

pub struct Config {
    pub sources: SourceLookup,
    pub me: Member,
    pub yt_dlp: String,
    pub downloads_dir: Option<std::path::PathBuf>,
    pub sink: Sink,
}

/// Copie de l'état sans rien qui permette de reconnaître le titre (interface, touches média, Discord).
fn masked(mut s: SessionSnapshot) -> SessionSnapshot {
    if let Some(game) = &mut s.blind { game.redact(true); }
    let hint = "Devine le titre";
    if let Some(item) = s.anchor.item.as_mut() {
        item.track = Track { id: format!("blind:{}", item.uid), title: "Blind test".into(), artist: hint.into(), duration_ms: item.track.duration_ms, ..Default::default() };
    }
    s
}

fn new_session_id() -> String {
    use rand::Rng;
    let mut r = rand::rng();
    (0..8).map(|_| char::from(b"abcdefghijkmnpqrstuvwxyz23456789"[r.random_range(0..32)])).collect()
}

impl Controller {
    pub fn start(cfg: Config, lib: Arc<Library>, ui: UiSink, rt: tokio::runtime::Handle) -> Result<Controller, String> {
        let yt = InnerTube::new("FR", "fr").map_err(|e| e.to_string())?;
        let resolver = Resolver::new(cfg.yt_dlp);
        let dl_dir = cfg.downloads_dir.clone();
        let (r2, h2) = (resolver.clone(), rt.clone());
        let meta: Arc<Mutex<HashMap<String, Track>>> = Default::default();
        let (meta2, yt2, sources, addon) = (meta.clone(), yt.clone(), cfg.sources.clone(), unison_net::addon::AddonClient::new(yt.http().clone()));
        let local_files: Arc<std::sync::OnceLock<LocalLookup>> = Default::default();
        let local2 = local_files.clone();
        let saavn = Saavn::new(yt.http().clone());
        let saavn_prefs: Arc<SaavnPrefs> = Default::default();
        let (saavn2, prefs2) = (saavn.clone(), saavn_prefs.clone());
        let opener: Opener = Arc::new(move |id| {
            let downloaded = |id: &str| {
                let p = crate::files::path(dl_dir.as_ref()?, id, "m4a");
                std::fs::File::open(p).ok().map(|f| Box::new(FileSource(f)) as _)
            };
            let http = |info: unison_net::addon::StreamInfo| HttpSource::open(info.url.to_string(), info.headers, None);
            let mut id = id.to_string();
            // Fichier de l'ordinateur : lu là où il est.
            let local = unison_library::local::is_local(&id);
            if local {
                if let Some(path) = local2.get().and_then(|find| find(&id, None)) {
                    return std::fs::File::open(path).map(|f| Box::new(FileSource(f)) as _).map_err(|e| e.to_string());
                }
            }
            let imported = unison_net::addon::split_id(&id);
            if local || imported.is_some() {
                if let Some((cfg_id, tid)) = imported {
                    if let Some(file) = downloaded(&id) {
                        return Ok(file);
                    }
                    let info = if cfg_id == saavn::ID {
                        h2.block_on(saavn2.stream(tid, prefs2.kbps())).ok()
                    } else {
                        sources(cfg_id).and_then(|base| h2.block_on(addon.stream(&base, tid)).ok())
                    };
                    // Un fichier peut avoir disparu du serveur alors que la recherche le propose encore.
                    if let Some(src) = info.and_then(|i| http(i).ok()) {
                        return Ok(Box::new(src) as _);
                    }
                }
                // Source ou fichier absent : on retrouve le titre sur YouTube Music d'après son nom, son artiste et sa durée.
                let t = meta2.lock().unwrap().get(&id).cloned().ok_or("Source indisponible")?;
                id = h2.block_on(youtube_match(&yt2, &t))?;
                if let Some(file) = downloaded(&id) {
                    return Ok(file);
                }
            } else {
                if let Some(file) = downloaded(&id) {
                    return Ok(file);
                }
                if prefs2.substitute() {
                    let track = meta2.lock().unwrap().get(&id).cloned();
                    let info = track.and_then(|t| h2.block_on(async { tokio::time::timeout(SAAVN_BUDGET, saavn2.find(&t, prefs2.kbps())).await }).ok().flatten());
                    // Absent, trop lent ou illisible : YouTube Music prend le relais.
                    if let Some(src) = info.and_then(|i| http(i).ok()) {
                        return Ok(Box::new(src) as _);
                    }
                }
            }
            let s = match h2.block_on(r2.resolve(&id)) {
                Ok(s) => s,
                Err(e) if unison_net::resolve::is_age_gated(&e.to_string()) => {
                    let track = meta2.lock().unwrap().get(&id).cloned();
                    let alternative = if let Some(t) = track {
                        if let Some(file) = local2.get()
                            .and_then(|find| find(&id, Some(&t)))
                            .and_then(|path| std::fs::File::open(path).ok())
                        {
                            return Ok(Box::new(FileSource(file)) as _);
                        }
                        let info = h2.block_on(async {
                            tokio::time::timeout(SAAVN_BUDGET, saavn2.find(&t, prefs2.kbps())).await
                        }).ok().flatten();
                        if let Some(src) = info.and_then(|i| http(i).ok()) {
                            return Ok(Box::new(src) as _);
                        }
                        h2.block_on(async {
                            tokio::time::timeout(std::time::Duration::from_secs(12), r2.public_alternative(&yt2, &t)).await
                        }).ok().flatten()
                    } else {
                        None
                    };
                    let stream = alternative.ok_or("YouTube demande une vérification d’âge pour cette vidéo. Aucune autre version accessible trouvée.")?;
                    // Renouveler l’adresse de la publication retenue, sans modifier la file.
                    id = stream.video_id.clone();
                    stream
                }
                Err(e) => return Err(e.to_string()),
            };
            // Adresse refusée en cours de route : on en redemande une, qui passera alors par yt-dlp.
            let (r, h, id) = (r2.clone(), h2.clone(), id);
            let renew: Renew = Arc::new(move || {
                let s = h.block_on(async {
                    r.invalidate(&id).await;
                    r.resolve(&id).await.ok()
                })?;
                Some(Link { url: s.url, headers: s.headers, len: s.content_length })
            });
            let link = Link { url: s.url, headers: s.headers, len: s.content_length };
            let src = HttpSource::open_renewable(link, Some(renew)).map_err(|e| e.to_string())?;
            Ok(Box::new(src) as _)
        });
        let (etx, erx) = mpsc::channel::<AudioEvent>();
        let engine = Arc::new(Engine::start(opener, etx, cfg.sink)?);
        let snap = SessionSnapshot {
            session_id: new_session_id(),
            host_name: cfg.me.name.clone(),
            members: vec![Member { is_host: true, ..cfg.me.clone() }],
            ..Default::default()
        };
        let st = State {
            snap,
            role: Role::Solo,
            me: cfg.me,
            clock: ClockSync::new(),
            tokens: HashMap::new(),
            next_token: 1,
            cur: None,
            preloaded: None,
            failed_preload: HashSet::new(),
            retried: HashSet::new(),
            nudging: false,
            last_anchor: (0, 0, false),
            last_position: None,
            radio_for: None,
            loading: false,
            start_ms: 0,
            ctx: None,
            listen: None,
            bass: 0,
            blind: None,
            undo: None,
            volume: 1.0,
            sleep: None,
            sleep_gain: 1.0,
        };
        let c = Controller {
            st: Arc::new(Mutex::new(st)),
            engine,
            logic: Arc::new(SessionLogic::new()),
            ui,
            yt,
            resolver,
            local_files,
            saavn,
            saavn_prefs,
            lib,
            rt: rt.clone(),
            meta,
            net: Arc::new(Mutex::new(None)),
        };
        let c2 = c.clone();
        std::thread::Builder::new()
            .name("unison-audio-events".into())
            .spawn(move || {
                while let Ok(e) = erx.recv() {
                    c2.on_audio_event(e);
                }
            })
            .map_err(|e| e.to_string())?;
        let c3 = c.clone();
        rt.spawn(async move {
            let mut n: u64 = 0;
            let mut iv = tokio::time::interval(std::time::Duration::from_millis(25));
            iv.set_missed_tick_behavior(tokio::time::MissedTickBehavior::Skip);
            loop {
                iv.tick().await;
                n += 1;
                c3.tick(n % 10 == 0);
            }
        });
        Ok(c)
    }

    // ---- accès ----

    pub fn snapshot(&self) -> SessionSnapshot {
        self.st.lock().unwrap().snap.clone()
    }

    /// Ce qui joue (l'ancre) et si l'on est à plusieurs, sans copier toute la file comme [`Self::snapshot`].
    pub fn anchor(&self) -> (PlayAnchor, bool) {
        let st = self.st.lock().unwrap();
        (st.snap.anchor.clone(), st.snap.shared())
    }

    /// A blind test hides the track: nothing should show or control it from outside. That is this computer's own
    /// game, or one an Android host started in a shared session.
    pub fn in_blind_test(&self) -> bool {
        let st = self.st.lock().unwrap();
        st.blind.is_some() || st.snap.blind.is_some()
    }

    /// L'état tel que l'interface peut le montrer : le titre à deviner d'un blind test est caché.
    pub fn snapshot_for_ui(&self) -> SessionSnapshot {
        let snap = self.snapshot();
        if self.in_blind_test() { masked(snap) } else { snap }
    }

    pub fn me(&self) -> Member {
        self.st.lock().unwrap().me.clone()
    }

    /// Nouveau nom ou nouvelle couleur : visibles tout de suite, aussi par les invités. Chez un autre hôte, ils
    /// serviront à la prochaine connexion.
    pub fn update_me(&self, name: &str, color: i32) {
        let snap = {
            let mut st = self.st.lock().unwrap();
            st.me.name = name.into();
            st.me.color = color;
            if matches!(st.role, Role::Guest) {
                return;
            }
            let id = st.me.id.clone();
            st.snap.host_name = name.into();
            for m in st.snap.members.iter_mut().filter(|m| m.id == id) {
                m.name = name.into();
                m.color = color;
            }
            st.snap.version += 1;
            st.snap.clone()
        };
        self.publish(snap);
    }

    pub fn host_now(&self) -> i64 {
        let st = self.st.lock().unwrap();
        match st.role {
            Role::Guest => st.clock.host_now(system_now()),
            _ => system_now(),
        }
    }

    /// Indique où trouver les fichiers de l'ordinateur (à appeler une fois, au démarrage).
    pub fn set_local_files(&self, find: LocalLookup) {
        let _ = self.local_files.set(find);
    }

    pub fn set_context(&self, ctx: Option<PlayContext>) {
        self.st.lock().unwrap().ctx = ctx;
    }

    pub fn set_volume(&self, v: f32) {
        let mut st = self.st.lock().unwrap();
        st.volume = v;
        let gain = st.sleep.map_or(1.0, |t| t.gain(system_now()));
        self.engine.set_volume(v * gain);
    }

    // ---- minuteur de sommeil ----

    pub fn sleep_timer(&self) -> Option<SleepStatus> {
        self.st.lock().unwrap().sleep.map(Into::into)
    }

    /// Arme (ou remplace) le minuteur. Seulement en écoute seul : à plusieurs, une pause couperait tout le monde.
    /// Renvoie `false` (sans rien armer) quand on écoute à plusieurs.
    pub fn set_sleep_timer(&self, timer: SleepTimer) -> bool {
        {
            let mut st = self.st.lock().unwrap();
            if !Self::alone(&st) {
                return false;
            }
            st.sleep = Some(timer);
            st.sleep_gain = timer.gain(system_now());
            self.engine.set_volume(st.volume * st.sleep_gain);
            if timer == SleepTimer::TrackEnd {
                // Le titre suivant ne doit pas s'enchaîner, même s'il est déjà préparé.
                st.preloaded = None;
                self.engine.cancel_preload();
            }
        }
        (self.ui)(UiEvent::Sleep { timer: Some(timer.into()) });
        self.reconcile();
        true
    }

    pub fn cancel_sleep_timer(&self) {
        {
            let mut st = self.st.lock().unwrap();
            if st.sleep.take().is_none() {
                return;
            }
            st.sleep_gain = 1.0;
            self.engine.set_volume(st.volume);
        }
        (self.ui)(UiEvent::Sleep { timer: None });
        self.reconcile();
    }

    fn alone(st: &State) -> bool {
        matches!(st.role, Role::Solo) && !st.snap.shared()
    }

    /// Baisse le son à l'approche de l'arrêt, puis met en pause ; annule le minuteur si on passe à plusieurs.
    fn sleep_tick(&self) {
        let (expired, shared) = {
            let mut st = self.st.lock().unwrap();
            let Some(timer) = st.sleep else { return };
            let now = system_now();
            let shared = !Self::alone(&st);
            let expired = !shared && timer.due(now);
            let gain = timer.gain(now);
            // Hors des dernières secondes, le gain reste 1 : rien à redire au moteur 40 fois par seconde.
            if !shared && !expired && (gain - st.sleep_gain).abs() > 0.002 {
                st.sleep_gain = gain;
                self.engine.set_volume(st.volume * gain);
            }
            (expired, shared)
        };
        if expired {
            // La pause d'abord : rendre le volume avant ferait entendre un éclat.
            self.dispatch(Cmd::Pause);
        }
        if expired || shared {
            self.cancel_sleep_timer();
        }
    }

    pub fn set_bass(&self, level: usize) {
        self.st.lock().unwrap().bass = level;
        self.engine.set_bass(level);
    }

    pub fn current_position(&self) -> Option<(String, i64)> {
        let st = self.st.lock().unwrap();
        let (tok, ms) = self.engine.position()?;
        st.tokens.get(&tok).map(|u| (u.clone(), ms))
    }

    // ---- blind test ----

    pub fn shared_blind_start(&self, config: blind::Config, rounds: Vec<blind::Round>) -> Result<(), String> {
        let snap = {
            let mut st = self.st.lock().unwrap();
            if !matches!(st.role, Role::Host) || st.blind.is_some() {
                return Err("Seul l’hôte peut lancer la partie".into());
            }
            blind::start(&mut st.snap, config, rounds, system_now())?;
            st.snap.clone()
        };
        self.publish(snap);
        Ok(())
    }

    pub fn shared_blind_end(&self) {
        let snap = {
            let mut st = self.st.lock().unwrap();
            if !matches!(st.role, Role::Host) || st.snap.blind.is_none() { return; }
            blind::end(&mut st.snap);
            st.snap.clone()
        };
        self.publish(snap);
    }

    fn shared_blind_tick(&self, failed_token: Option<u64>) {
        let snap = {
            let mut st = self.st.lock().unwrap();
            if !matches!(st.role, Role::Host) || st.snap.blind.is_none() { return; }
            if let Some(token) = failed_token {
                if st.cur.as_ref().map(|c| c.0) != Some(token) { return; }
            }
            let version = st.snap.version;
            blind::tick(&mut st.snap, system_now(), failed_token.is_some());
            if version == st.snap.version { return; }
            st.snap.clone()
        };
        self.publish(snap);
    }

    /// Commence une partie en solo : la lecture en cours est mise de côté.
    pub fn blind_start(&self) -> Result<(), String> {
        let mut st = self.st.lock().unwrap();
        if !matches!(st.role, Role::Solo) || st.snap.shared() {
            return Err("Quitte la session partagée pour jouer au blind test".into());
        }
        if st.blind.is_none() {
            let now = system_now();
            let mut saved = st.snap.clone();
            saved.anchor.position_ms = saved.anchor.position_at(now);
            saved.anchor.host_time_ms = now;
            saved.anchor.playing = false;
            st.blind = Some(saved);
        }
        Ok(())
    }

    /// Joue un extrait à partir de `offset_ms` et renvoie son identifiant de file. Le titre reste caché.
    pub fn blind_clip(&self, track: Track, offset_ms: i64) -> Result<String, String> {
        let (snap, uid) = {
            let mut st = self.st.lock().unwrap();
            if st.blind.is_none() {
                return Err("Aucune partie en cours".into());
            }
            let version = st.snap.version + 1;
            let uid = format!("blind-{version}");
            let item = QueueItem { uid: uid.clone(), track, added_by: st.me.id.clone() };
            let mut next = st.snap.clone();
            next.queue.clear();
            next.history.clear();
            next.queue_order.clear();
            next.round.clear();
            next.shuffle = false;
            next.repeat = RepeatMode::Off;
            next.autoplay = false;
            next.anchor = PlayAnchor { item: Some(item), position_ms: offset_ms.max(0), host_time_ms: system_now(), playing: true };
            next.version = version;
            st.snap = next.clone();
            (next, uid)
        };
        self.publish(snap);
        Ok(uid)
    }

    /// Termine la partie : la file d'avant revient, en pause.
    pub fn blind_end(&self) {
        let snap = {
            let mut st = self.st.lock().unwrap();
            let Some(mut saved) = st.blind.take() else { return };
            saved.version = st.snap.version + 1;
            st.snap = saved.clone();
            self.engine.stop();
            st.cur = None;
            st.preloaded = None;
            saved
        };
        self.publish(snap);
    }

    /// `preferred` : lire les titres depuis JioSaavn quand il les a.
    pub fn set_saavn(&self, preferred: bool, data_saver: bool) {
        self.saavn_prefs.preferred.store(preferred, Ordering::Relaxed);
        self.saavn_prefs.data_saver.store(data_saver, Ordering::Relaxed);
    }

    /// Débit demandé à JioSaavn.
    pub fn saavn_kbps(&self) -> u32 {
        self.saavn_prefs.kbps()
    }

    // ---- commandes ----

    /// Retire des titres à suivre, ou toute la file sans `uids` ; rend de quoi annuler, d'un coup, avec [`Self::undo_removal`].
    /// Réservé à l'hôte et au solo : un invité relaie seulement la demande.
    pub fn remove_pending(&self, uids: Option<Vec<String>>) -> Option<i64> {
        let cmds = match uids {
            None => vec![Cmd::Clear],
            Some(uids) => uids.into_iter().map(|uid| Cmd::Remove { uid }).collect(),
        };
        if matches!(self.st.lock().unwrap().role, Role::Guest) {
            cmds.into_iter().for_each(|cmd| {
                self.dispatch(cmd);
            });
            return None;
        }
        let snap = {
            let mut st = self.st.lock().unwrap();
            if matches!(st.role, Role::Guest) || st.blind.is_some() || st.snap.blind.is_some() {
                return None;
            }
            let next = cmds.iter().fold(st.snap.clone(), |s, cmd| self.logic.apply(&s, cmd, &st.me.id));
            if next.version == st.snap.version { return None; }
            let previous = std::mem::replace(&mut st.snap, next);
            st.undo = Some((st.snap.clone(), previous.queue, previous.queue_order));
            st.snap.clone()
        };
        let version = snap.version;
        self.publish(snap);
        Some(version)
    }

    /// Remet les titres retirés. Refusé si la file a été modifiée depuis ; la radio automatique, la pause ou un
    /// déplacement dans le titre ne comptent pas.
    pub fn undo_removal(&self, version: i64) -> bool {
        let snap = {
            let mut st = self.st.lock().unwrap();
            if matches!(st.role, Role::Guest) || st.blind.is_some() || st.snap.blind.is_some() { return false; }
            let Some((after, queue, order)) = st.undo.take() else { return false };
            if after.version != version || !only_radio_since(&after, &st.snap) { return false; }
            // La radio ajoutée entre-temps s'efface : elle reviendra quand la file sera de nouveau vide.
            st.radio_for = None;
            st.snap.queue = queue;
            st.snap.queue_order = order;
            st.snap.version += 1;
            st.snap.clone()
        };
        self.publish(snap);
        true
    }

    /// Commande d'un membre local : l'hôte (ou le solo) l'applique, l'invité la relaie à l'hôte. Faux si elle est
    /// refusée ou n'a pas pu partir.
    pub fn dispatch(&self, cmd: Cmd) -> bool {
        // Pendant un blind test, les touches média ne peuvent que mettre en pause et reprendre.
        if self.st.lock().unwrap().blind.is_some() && !matches!(cmd, Cmd::Pause | Cmd::Resume) {
            return false;
        }
        let guest = matches!(self.st.lock().unwrap().role, Role::Guest);
        if guest {
            return crate::together::send_cmd(self, cmd);
        }
        let me = self.st.lock().unwrap().me.id.clone();
        self.apply_as(&me, cmd);
        true
    }

    /// Applique une commande de `by` (hôte ou solo) et diffuse le nouvel état.
    pub fn apply_as(&self, by: &str, cmd: Cmd) {
        let snap = {
            let mut st = self.st.lock().unwrap();
            let next = self.logic.apply(&st.snap, &cmd, by);
            if next.version == st.snap.version {
                return;
            }
            st.snap = next.clone();
            next
        };
        self.publish(snap);
    }

    /// Lance `track` directement à `position_ms`, pour reprendre l'écoute d'un autre appareil. Seulement en
    /// écoute seul : à plusieurs, c'est la session qui décide.
    pub fn play_at(&self, track: Track, position_ms: i64) {
        let snap = {
            let mut st = self.st.lock().unwrap();
            if matches!(st.role, Role::Guest) || st.snap.shared() || st.blind.is_some() {
                return;
            }
            let me = st.me.id.clone();
            let mut next = self.logic.apply(&st.snap, &Cmd::PlayAll { tracks: vec![track], index: 0, shuffle: false }, &me);
            next.anchor.position_ms = position_ms.max(0);
            st.ctx = None;
            st.snap = next.clone();
            next
        };
        self.publish(snap);
    }

    /// Continue ici la lecture d'un autre appareil : sa file remplace la nôtre, à la position donnée par l'ancre.
    pub fn take(&self, from: SessionSnapshot) {
        if self.in_blind_test() {
            return;
        }
        let snap = {
            let mut st = self.st.lock().unwrap();
            if matches!(st.role, Role::Guest) || st.snap.shared() {
                return;
            }
            let mut next = st.snap.clone();
            next.queue = from.queue;
            next.history = from.history;
            next.anchor = from.anchor;
            next.anchor.host_time_ms = system_now();
            next.repeat = from.repeat;
            next.shuffle = from.shuffle;
            next.autoplay = from.autoplay;
            next.queue_order = from.queue_order;
            next.round = from.round;
            next.version += 1;
            st.ctx = None;
            st.snap = next.clone();
            next
        };
        self.publish(snap);
    }

    pub fn publish(&self, snap: SessionSnapshot) {
        crate::together::broadcast(self, &snap);
        let hidden = self.st.lock().unwrap().blind.is_some() || snap.blind.is_some();
        let shown = if hidden { masked(snap) } else { snap };
        (self.ui)(UiEvent::State { snapshot: shown });
        self.reconcile();
    }

    /// Remplace l'état (reçu de l'hôte) côté invité.
    pub fn adopt(&self, snap: SessionSnapshot) {
        self.apply_snapshot(snap, false);
    }

    pub(crate) fn apply_snapshot(&self, snap: SessionSnapshot, guest_only: bool) {
        {
            let mut st = self.st.lock().unwrap();
            if guest_only && !matches!(st.role, Role::Guest) {
                return;
            }
            if snap.version < st.snap.version && snap.session_id == st.snap.session_id {
                return;
            }
            st.snap = snap.clone();
        }
        let shown = if snap.blind.is_some() { masked(snap) } else { snap };
        (self.ui)(UiEvent::State { snapshot: shown });
        self.reconcile();
    }

    pub fn play_tracks(&self, tracks: Vec<Track>, index: i32, shuffle: bool, ctx: Option<PlayContext>) {
        self.set_context(ctx);
        self.dispatch(Cmd::PlayAll { tracks, index, shuffle });
    }

    // ---- synchronisation avec le moteur ----

    fn host_now_locked(st: &State) -> i64 {
        match st.role {
            Role::Guest => st.clock.host_now(system_now()),
            _ => system_now(),
        }
    }

    pub(crate) fn reconcile(&self) {
        let mut st = self.st.lock().unwrap();
        let snap = st.snap.clone();
        let Some(item) = snap.anchor.item.clone() else {
            if st.cur.is_some() {
                self.engine.stop();
                st.cur = None;
                st.preloaded = None;
            }
            return;
        };
        let host_now = Self::host_now_locked(&st);
        let uid = item.uid.clone();
        let shared = snap.shared();
        self.saavn_prefs.shared.store(shared || !matches!(st.role, Role::Solo), Ordering::Relaxed);
        if st.cur.as_ref().map(|c| &c.1) != Some(&uid) {
            let start = if shared { snap.anchor.position_at(host_now).max(0) } else { snap.anchor.position_ms.max(0) };
            if let Some((tok, u)) = st.preloaded.clone().filter(|(_, u)| *u == uid) {
                // Déjà préparé : le moteur y passe tout seul à la fin du titre en cours.
                st.cur = Some((tok, u));
                st.preloaded = None;
                if self.engine.position().map(|p| p.0) != Some(tok) {
                    self.start_track(&mut st, &item, start);
                }
            } else {
                self.start_track(&mut st, &item, start);
            }
            st.last_anchor = (snap.anchor.position_ms, snap.anchor.host_time_ms, snap.anchor.playing);
            st.nudging = false;
            self.engine.set_speed(1.0);
        } else {
            // Même titre : un saut demandé (seek, précédent) déplace la tête de lecture.
            let anchor_now = (snap.anchor.position_ms, snap.anchor.host_time_ms, snap.anchor.playing);
            let changed = anchor_now != st.last_anchor;
            // Position que l'ancre aurait eue sans saut : une pause ou une reprise ne déplace pas le titre.
            let (ms, at, playing) = st.last_anchor;
            let expected = if playing { ms + (anchor_now.1 - at).max(0) } else { ms };
            st.last_anchor = anchor_now;
            if st.loading && (anchor_now.0 - expected).abs() > SEEK_TOLERANCE_MS {
                // Pas encore de son : le titre commencera à l'endroit demandé.
                st.start_ms = if shared { snap.anchor.position_at(host_now) } else { anchor_now.0 }.max(0);
                self.engine.seek(st.start_ms as u64);
            } else if let (true, Some((tok, pos))) = (changed, self.engine.position()) {
                if Some(tok) == st.cur.as_ref().map(|c| c.0) {
                    let want = snap.anchor.position_at(host_now);
                    let drift = pos - want;
                    if gapless::needs_jump(shared, changed, drift, 1_500, sync_policy::NUDGE_BAND_MS) {
                        self.engine.seek(want.max(0) as u64);
                    }
                }
            }
        }
        let go = snap.anchor.playing && host_now >= snap.anchor.host_time_ms;
        self.engine.set_playing(go);

        if snap.blind.is_some() { return; }

        // Titre suivant : préparé à l'avance pour un enchaînement sans coupure.
        let stop_here = st.sleep == Some(SleepTimer::TrackEnd);
        match gapless::upcoming(&snap).filter(|_| !stop_here) {
            Some(next) if next.uid != uid || snap.repeat == RepeatMode::One => {
                let have = st.preloaded.as_ref().map(|p| &p.1) == Some(&next.uid);
                if !have && !st.failed_preload.contains(&next.uid) && st.cur.is_some() {
                    let tok = Self::alloc(&mut st, &next.uid);
                    self.meta.lock().unwrap().insert(next.track.id.clone(), next.track.clone());
                    st.preloaded = Some((tok, next.uid.clone()));
                    self.engine.preload(tok, &next.track.id);
                }
            }
            _ => {
                st.preloaded = None;
            }
        }

        // Radio : la file se prolonge toute seule.
        let not_guest = !matches!(st.role, Role::Guest);
        if not_guest && snap.autoplay && snap.queue.is_empty() && snap.repeat == RepeatMode::Off && st.radio_for.as_deref() != Some(&uid) {
            st.radio_for = Some(uid.clone());
            let this = self.clone();
            let seed = item.track.clone();
            self.rt.spawn(async move {
                let tracks = loop {
                    match this.radio(&seed).await {
                        Ok(tracks) => break tracks,
                        Err(_) => tokio::time::sleep(RADIO_RETRY).await,
                    }
                    if !this.wants_radio(&uid) {
                        return;
                    }
                };
                let mut known: HashSet<String> = {
                    let st = this.st.lock().unwrap();
                    st.snap.history.iter().map(|h| h.track.id.clone()).collect()
                };
                known.extend(this.lib.hidden_recommendations().unwrap_or_default());
                let tracks: Vec<Track> = tracks.into_iter().filter(|t| !known.contains(&t.id)).take(25).collect();
                this.radio_found(&uid, tracks);
            });
        }
    }

    /// Des titres proches de `seed`. Un fichier ou un titre d'une autre source est d'abord retrouvé sur YouTube Music,
    /// qui ne connaît pas son identifiant.
    async fn radio(&self, seed: &Track) -> Result<Vec<Track>, String> {
        let id = if unison_library::local::is_local(&seed.id) || unison_net::addon::split_id(&seed.id).is_some() {
            match youtube_find(&self.yt, seed).await? {
                Some(id) => id,
                None => return Ok(vec![]),
            }
        } else {
            seed.id.clone()
        };
        self.yt.radio(&id).await.map_err(|e| e.to_string())
    }

    /// Vrai si la suite du titre `uid` manque encore ; sinon, elle sera redemandée quand il le faudra.
    fn wants_radio(&self, uid: &str) -> bool {
        let mut st = self.st.lock().unwrap();
        let s = &st.snap;
        let needed = !matches!(st.role, Role::Guest) && s.autoplay && s.queue.is_empty() && s.repeat == RepeatMode::Off
            && s.anchor.item.as_ref().is_some_and(|i| i.uid == uid);
        if !needed && st.radio_for.as_deref() == Some(uid) {
            st.radio_for = None;
        }
        needed
    }

    /// Ajoute la suite trouvée pour le titre `uid`, si la file en a encore besoin : des titres ont pu y être remis
    /// pendant la recherche.
    pub fn radio_found(&self, uid: &str, tracks: Vec<Track>) {
        if tracks.is_empty() {
            return;
        }
        if !self.wants_radio(uid) {
            return;
        }
        let snap = {
            let mut st = self.st.lock().unwrap();
            let s = &st.snap;
            let next = self.logic.apply(s, &Cmd::AddMany { tracks, play_next: false, auto: true }, AUTO);
            if next.version == s.version {
                return;
            }
            st.snap = next.clone();
            next
        };
        self.publish(snap);
    }

    fn alloc(st: &mut State, uid: &str) -> u64 {
        let t = st.next_token;
        st.next_token += 1;
        st.tokens.insert(t, uid.to_string());
        if st.tokens.len() > 64 {
            let keep: HashSet<u64> = st.cur.iter().chain(st.preloaded.iter()).map(|c| c.0).chain([t]).collect();
            let cutoff = t.saturating_sub(32);
            st.tokens.retain(|k, _| keep.contains(k) || *k > cutoff);
        }
        t
    }

    fn start_track(&self, st: &mut State, item: &QueueItem, start_ms: i64) {
        let tok = Self::alloc(st, &item.uid);
        self.meta.lock().unwrap().insert(item.track.id.clone(), item.track.clone());
        st.cur = Some((tok, item.uid.clone()));
        st.preloaded = None;
        st.loading = true;
        st.start_ms = start_ms.max(0);
        st.nudging = false;
        self.engine.set_speed(1.0);
        self.engine.play(tok, &item.track.id, st.start_ms as u64);
    }

    /// Appelé toutes les 25 ms : départ différé, dérive, secours de fin de titre, position affichée.
    fn tick(&self, emit: bool) {
        self.shared_blind_tick(None);
        self.sleep_tick();
        let mut action: Option<Box<dyn FnOnce(&Controller)>> = None;
        let mut position: Option<UiEvent> = None;
        let mut heard: Option<Heard> = None;
        {
            let mut guard = self.st.lock().unwrap();
            // Lu sur place : copier tout l'état (la file entière) 40 fois par seconde coûtait cher pour une grande file.
            let st = &mut *guard;
            let host_now = Self::host_now_locked(st);
            let go = st.snap.anchor.item.is_some() && st.snap.anchor.playing && host_now >= st.snap.anchor.host_time_ms;
            if go != self.engine.is_playing() {
                self.engine.set_playing(go);
            }
            let pos = self.engine.position();
            let cur_tok = st.cur.as_ref().map(|c| c.0);
            if let (Some((tok, p)), true) = (pos, go) {
                if Some(tok) == cur_tok && !st.loading {
                    heard = Self::count_listen(st, p);
                    let want = st.snap.anchor.position_at(host_now);
                    let drift = p - want;
                    if st.snap.shared() {
                        match sync_policy::decide(drift, st.nudging) {
                            SyncAction::Hold => {
                                if st.nudging {
                                    st.nudging = false;
                                    self.engine.set_speed(1.0);
                                }
                            }
                            SyncAction::Nudge(s) => {
                                st.nudging = true;
                                self.engine.set_speed(s);
                            }
                            SyncAction::Jump => {
                                st.nudging = false;
                                self.engine.set_speed(1.0);
                                self.engine.seek(want.max(0) as u64);
                            }
                        }
                    } else if !matches!(st.role, Role::Guest) && drift.abs() > 250 {
                        // Seul, le lecteur fait foi : l'ancre se recale sur sa position réelle.
                        let uid = st.cur.as_ref().map(|c| c.1.clone());
                        if let Some(uid) = uid {
                            if self.logic.reanchor(&mut st.snap, &uid, p) {
                                st.last_anchor = (st.snap.anchor.position_ms, st.snap.anchor.host_time_ms, st.snap.anchor.playing);
                            }
                        }
                    }
                }
            }
            // Secours : l'hôte avance quand le titre a dépassé sa durée sans que le moteur ne le dise (titre introuvable).
            if !matches!(st.role, Role::Guest) && self.logic.is_overdue(&st.snap, 4_000) && st.cur.is_some() && pos.is_none() {
                let uid = st.snap.anchor.item.as_ref().map(|i| i.uid.clone()).unwrap_or_default();
                action = Some(Box::new(move |c| c.end_of(&uid)));
            }
            if emit {
                let (uid, ms) = match (pos, cur_tok) {
                    (Some((tok, ms)), Some(ct)) if tok == ct && !st.loading => (st.tokens.get(&tok).cloned(), ms),
                    _ => (st.snap.anchor.item.as_ref().map(|i| i.uid.clone()), st.snap.anchor.position_at(host_now)),
                };
                // Rien ne bouge (pause, rien en lecture) : inutile de redire la même position 4 fois par seconde.
                let said = (uid, ms.max(0), st.snap.anchor.playing, st.loading);
                if said.2 || st.last_position.as_ref() != Some(&said) {
                    st.last_position = Some(said.clone());
                    let (uid, position_ms, playing, loading) = said;
                    position = Some(UiEvent::Position { uid, position_ms, playing, loading });
                }
            }
        }
        match heard {
            Some(Heard::Played(t, ctx, radio)) => drop(self.lib.record_play(&t, ctx.as_ref(), radio)),
            Some(Heard::Listened(t, at)) => drop(self.lib.record_listen(&t, at)),
            None => {}
        }
        if let Some(a) = action {
            a(self);
        }
        if let Some(p) = position {
            (self.ui)(p);
        }
    }

    /// Suit ce qu'on entend du titre en cours, à la position `p`.
    fn count_listen(st: &mut State, p: i64) -> Option<Heard> {
        let uid = st.cur.as_ref().map(|c| c.1.as_str())?;
        let l = st.listen.as_mut().filter(|l| l.uid == uid)?;
        let step = p - l.at;
        l.at = p;
        if (0..=MAX_STEP_MS).contains(&step) {
            l.heard_ms += step;
        }
        if !l.in_history && l.heard_ms >= frecency::HEARD_MS {
            l.in_history = true;
            return Some(Heard::Played(l.track.clone(), l.ctx.clone(), l.radio));
        }
        if !l.in_wrapped && l.heard_ms >= frecency::listen_ms(l.track.duration_ms) {
            l.in_wrapped = true;
            return Some(Heard::Listened(l.track.clone(), l.started_at));
        }
        None
    }

    fn end_of(&self, uid: &str) {
        let (snap, slept) = {
            let mut st = self.st.lock().unwrap();
            if st.snap.blind.is_some() { return; }
            let mut next = self.logic.ended(&st.snap, uid);
            if next.version == st.snap.version {
                return;
            }
            let slept = st.sleep == Some(SleepTimer::TrackEnd) && Self::alone(&st);
            if slept {
                // La file avance, mais le titre suivant attend en pause.
                next = self.logic.apply(&next, &Cmd::Pause, &st.me.id);
                st.sleep = None;
                st.cur = None;
                st.preloaded = None;
                self.engine.stop();
            }
            st.snap = next.clone();
            (next, slept)
        };
        if slept {
            (self.ui)(UiEvent::Sleep { timer: None });
        }
        self.publish(snap);
    }

    fn on_audio_event(&self, e: AudioEvent) {
        match e {
            AudioEvent::Loading { .. } => {}
            AudioEvent::NoOutput { message } => {
                (self.ui)(UiEvent::Error { message: format!("Aucun son : {message}. La lecture reprendra dès qu'une sortie audio sera disponible.") });
            }
            AudioEvent::Started { token } => {
                let mut advance: Option<String> = None;
                {
                    let mut st = self.st.lock().unwrap();
                    st.loading = false;
                    let uid = st.tokens.get(&token).cloned();
                    if st.cur.as_ref().map(|c| c.0) != Some(token) {
                        if let (Some((ptok, _)), Some(uid)) = (st.preloaded.clone(), uid.clone()) {
                            if ptok == token {
                                // Enchaînement sans coupure : le moteur est passé au titre préparé.
                                advance = st.cur.as_ref().map(|c| c.1.clone());
                                st.cur = Some((token, uid));
                                st.preloaded = None;
                                st.nudging = false;
                                self.engine.set_speed(1.0);
                            }
                        }
                    }
                    // Les extraits d'un blind test n'entrent pas dans l'historique.
                    let uid = uid.filter(|_| st.blind.is_none() && st.snap.blind.is_none());
                    // Relancé après une erreur, c'est la même écoute ; enchaîné (titre en boucle compris), une nouvelle.
                    if let Some(uid) = uid.filter(|uid| advance.is_some() || st.listen.as_ref().is_none_or(|l| l.uid != *uid)) {
                        let item = std::iter::once(&st.snap.anchor.item).flatten().chain(st.snap.queue.iter()).find(|i| i.uid == uid).cloned();
                        if let Some(item) = item {
                            st.listen = Some(Listen {
                                uid,
                                radio: item.added_by == AUTO,
                                track: item.track,
                                ctx: st.ctx.clone(),
                                started_at: system_now(),
                                heard_ms: 0,
                                at: self.engine.position().map_or(0, |p| p.1),
                                in_history: false,
                                in_wrapped: false,
                            });
                        }
                    }
                }
                if let Some(prev) = advance {
                    let guest = matches!(self.st.lock().unwrap().role, Role::Guest);
                    if !guest {
                        self.end_of(&prev);
                    }
                }
            }
            AudioEvent::Ended { token } => {
                let (uid, guest) = {
                    let st = self.st.lock().unwrap();
                    (st.tokens.get(&token).cloned(), matches!(st.role, Role::Guest))
                };
                if let (Some(uid), false) = (uid, guest) {
                    self.end_of(&uid);
                }
            }
            AudioEvent::Error { token, message } => {
                let mut retry: Option<(QueueItem, i64)> = None;
                let mut report = false;
                {
                    let mut st = self.st.lock().unwrap();
                    if st.cur.as_ref().map(|c| c.0) == Some(token) {
                        let item = st.snap.anchor.item.clone();
                        if let (Some(item), true) = (item, st.retried.insert(token)) {
                            // Lien expiré ou refusé : on en demande un neuf et on relance au même endroit.
                            let pos = self.engine.position().filter(|p| p.0 == token).map_or(st.start_ms, |p| p.1);
                            retry = Some((item, pos));
                        } else {
                            st.loading = false;
                            report = true;
                        }
                    } else if st.preloaded.as_ref().map(|p| p.0) == Some(token) {
                        if let Some((_, uid)) = st.preloaded.take() {
                            st.failed_preload.insert(uid);
                        }
                    }
                }
                if let Some((item, pos)) = retry {
                    let this = self.clone();
                    let id = item.track.id.clone();
                    self.rt.spawn(async move {
                        // Erreur de lecture générique (coupure, décodage...) : rien ne dit que l'adresse directe
                        // était en cause, donc on ne la bannit pas pour ce titre.
                        this.resolver.forget(&id).await;
                        let mut st = this.st.lock().unwrap();
                        if st.snap.anchor.item.as_ref().map(|i| &i.uid) == Some(&item.uid) {
                            this.start_track(&mut st, &item, pos);
                            let tok = st.cur.as_ref().map(|c| c.0).unwrap_or(0);
                            st.retried.insert(tok);
                        }
                    });
                }
                if report {
                    self.shared_blind_tick(Some(token));
                    (self.ui)(UiEvent::Error { message: format!("Lecture impossible : {message}") });
                }
            }
        }
    }
}
