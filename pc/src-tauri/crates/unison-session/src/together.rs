//! Session partagée : l'hôte ouvre un serveur WebSocket sur le réseau local, les invités s'y connectent.
//! Protocole v4, compatible avec l'app Android (voir `unison-core::protocol`).
use crate::controller::{Controller, Role, UiEvent};
use futures_util::{SinkExt, StreamExt};
use serde::Serialize;
use std::collections::HashMap;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use tokio::net::{TcpListener, TcpStream};
use tokio::sync::mpsc::{unbounded_channel, UnboundedSender, WeakUnboundedSender};
use tokio_tungstenite::tungstenite::Message;
use unison_core::model::*;
use unison_core::protocol::{Cmd, JoinInfo, Msg, PROTOCOL};
use unison_core::session_logic::system_now;

#[derive(Debug, Clone, Serialize, PartialEq)]
#[serde(tag = "state", rename_all = "camelCase")]
pub enum Status {
    Idle,
    #[serde(rename_all = "camelCase")]
    Hosting { join_uri: String, host: String, port: u16 },
    Joining,
    #[serde(rename_all = "camelCase")]
    Guest { host_name: String },
    Lost,
    #[serde(rename_all = "camelCase")]
    Rejected { reason: String },
}

pub struct Link {
    kind: Kind,
    stop: tokio::sync::watch::Sender<bool>,
    pub status: Status,
}

enum Kind {
    Host { peers: Peers },
    Guest { out: UnboundedSender<String> },
}

/// Invités connectés : leur identifiant et la file d'envoi de leur connexion en cours.
type Peers = Arc<Mutex<HashMap<String, UnboundedSender<String>>>>;

/// Rythme des pings.
const PING_EVERY: Duration = if cfg!(test) { Duration::from_millis(100) } else { Duration::from_secs(10) };
/// Sans rien recevoir pendant ce temps, l'autre appareil est parti sans prévenir (veille, Wi-Fi coupé).
const SILENCE: Duration = if cfg!(test) { Duration::from_millis(800) } else { Duration::from_secs(35) };

const ALPHABET: &[u8] = b"abcdefghijkmnpqrstuvwxyz23456789";

fn token(n: usize) -> String {
    use rand::Rng;
    let mut r = rand::rng();
    (0..n).map(|_| char::from(ALPHABET[r.random_range(0..ALPHABET.len())])).collect()
}

/// Adresse IPv4 locale de la route par défaut (aucun paquet n'est envoyé).
pub fn local_ipv4() -> Option<String> {
    let s = std::net::UdpSocket::bind("0.0.0.0:0").ok()?;
    s.connect("192.0.2.1:9").ok()?;
    match s.local_addr().ok()?.ip() {
        std::net::IpAddr::V4(v4) if !v4.is_loopback() => Some(v4.to_string()),
        _ => None,
    }
}

fn set_status(c: &Controller, st: Status) {
    if let Some(l) = c.net.lock().unwrap().as_mut() {
        l.status = st.clone();
    }
    (c.ui)(UiEvent::Together { status: st });
}

pub fn status(c: &Controller) -> Status {
    c.net.lock().unwrap().as_ref().map(|l| l.status.clone()).unwrap_or(Status::Idle)
}

fn for_guest(mut snap: SessionSnapshot, id: &str) -> SessionSnapshot {
    if let Some(game) = &mut snap.blind {
        if game.config.impostor && let Some(item) = &mut snap.anchor.item {
            item.track = game.track_for(id).clone();
            if game.phase == unison_core::blind::Phase::Guess {
                game.rounds[game.round].track = item.track.clone();
            }
        }
        game.redact(false);
    }
    snap
}

pub(crate) fn broadcast(c: &Controller, snap: &SessionSnapshot) {
    let net = c.net.lock().unwrap();
    if let Some(Link { kind: Kind::Host { peers }, .. }) = net.as_ref() {
        let individual = snap.blind.as_ref().is_some_and(|g| g.config.impostor);
        let mut common = None;
        for (id, tx) in peers.lock().unwrap().iter() {
            let encode = || Msg::State { snapshot: for_guest(snap.clone(), id) }.encode();
            let text = if individual { encode() } else { common.get_or_insert_with(encode).clone() };
            let _ = tx.send(text);
        }
    }
}

/// Relaie une commande à l'hôte. Faux si elle n'est pas partie : pendant une reconnexion, elle attend son retour.
pub(crate) fn send_cmd(c: &Controller, cmd: Cmd) -> bool {
    match c.net.lock().unwrap().as_ref() {
        Some(Link { kind: Kind::Guest { out }, status, .. }) => out.send(Msg::Command { cmd }.encode()).is_ok() && matches!(status, Status::Guest { .. }),
        _ => false,
    }
}

fn change_members(c: &Controller, f: impl FnOnce(&mut SessionSnapshot)) {
    let snap = {
        let mut st = c.st.lock().unwrap();
        let mut n = st.snap.clone();
        f(&mut n);
        n.version += 1;
        st.snap = n.clone();
        n
    };
    c.publish(snap);
}

// ---------- hôte ----------

pub async fn host_start(c: &Controller) -> Result<JoinInfo, String> {
    if c.net.lock().unwrap().is_some() {
        return Err("Une session est déjà ouverte".into());
    }
    let ip = local_ipv4().ok_or("Aucune adresse réseau locale trouvée")?;
    let listener = TcpListener::bind("0.0.0.0:0").await.map_err(|e| e.to_string())?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    let secret = token(16);
    let (name, sid) = {
        let st = c.st.lock().unwrap();
        (st.me.name.clone(), st.snap.session_id.clone())
    };
    let info = JoinInfo { session_id: sid.clone(), secret: secret.clone(), host_name: name, transport: TransportKind::Lan, host: Some(ip.clone()), port: Some(port) };
    let (stop_tx, stop_rx) = tokio::sync::watch::channel(false);
    let peers: Peers = Default::default();
    {
        *c.net.lock().unwrap() = Some(Link { kind: Kind::Host { peers: peers.clone() }, stop: stop_tx, status: Status::Hosting { join_uri: info.to_uri(), host: ip, port } });
        c.st.lock().unwrap().role = Role::Host;
    }
    change_members(c, |s| s.transport = TransportKind::Lan);
    let st = status(c);
    (c.ui)(UiEvent::Together { status: st });

    let ctl = c.clone();
    let mut stop = stop_rx.clone();
    tokio::spawn(async move {
        loop {
            tokio::select! {
                _ = stop.changed() => break,
                acc = listener.accept() => {
                    let Ok((stream, _)) = acc else { continue };
                    let _ = stream.set_nodelay(true);
                    let (ctl, peers, secret, stop) = (ctl.clone(), peers.clone(), secret.clone(), stop_rx.clone());
                    tokio::spawn(async move { host_peer(ctl, stream, peers, secret, stop).await });
                }
            }
        }
    });
    Ok(info)
}

/// Oublie la connexion `mine` de `id`, sauf si l'invité est déjà revenu par une autre. Vrai s'il est parti.
fn forget_peer(peers: &Peers, id: &str, mine: &WeakUnboundedSender<String>) -> bool {
    let mut peers = peers.lock().unwrap();
    let current = matches!((peers.get(id), mine.upgrade()), (Some(p), Some(m)) if p.same_channel(&m));
    if current {
        peers.remove(id);
    }
    current
}

async fn host_peer(c: Controller, stream: TcpStream, peers: Peers, secret: String, mut stop: tokio::sync::watch::Receiver<bool>) {
    let Ok(ws) = tokio_tungstenite::accept_async(stream).await else { return };
    let (mut sink, mut stream) = ws.split();
    let hello = match tokio::time::timeout(Duration::from_secs(10), stream.next()).await {
        Ok(Some(Ok(Message::Text(t)))) => Msg::decode(t.as_str()),
        _ => None,
    };
    let Some(Msg::Hello { device_id, name, color, secret: given, v }) = hello else { return };
    if v != PROTOCOL || given != secret {
        let reason = if v != PROTOCOL { "Version incompatible" } else { "Code de session invalide" };
        let _ = sink.send(Message::Text(Msg::Rejected { reason: reason.into() }.encode().into())).await;
        return;
    }
    // Une copie de l'app garde l'identifiant de l'original : l'accepter remplacerait l'hôte dans la liste.
    if device_id == c.me().id {
        let _ = sink.send(Message::Text(Msg::Rejected { reason: "Cet appareil a le même identifiant que l'hôte".into() }.encode().into())).await;
        return;
    }
    let member = Member { id: device_id.clone(), name: name.chars().take(20).collect(), color, is_host: false };
    let (tx, mut rx) = unbounded_channel::<String>();
    // Seule la liste garde la file d'envoi : la remplacer (invité revenu) termine l'ancienne connexion.
    let mine = tx.downgrade();
    peers.lock().unwrap().insert(device_id.clone(), tx);
    let m2 = member.clone();
    change_members(&c, |s| {
        s.members.retain(|m| m.id != m2.id);
        s.members.push(m2);
    });
    let welcome = Msg::Welcome { member_id: device_id.clone(), snapshot: for_guest(c.snapshot(), &device_id) }.encode();
    if sink.send(Message::Text(welcome.into())).await.is_err() {
        if forget_peer(&peers, &device_id, &mine) {
            change_members(&c, |s| s.members.retain(|m| m.id != device_id));
        }
        return;
    }
    let mut writer = tokio::spawn(async move {
        // Ping WebSocket : chaque client y répond tout seul, quelle que soit la version de l'app.
        let mut ping = tokio::time::interval(PING_EVERY);
        loop {
            let m = tokio::select! {
                t = rx.recv() => match t {
                    Some(t) => Message::Text(t.into()),
                    None => break,
                },
                _ = ping.tick() => Message::Ping(Default::default()),
            };
            if sink.send(m).await.is_err() {
                break;
            }
        }
        let _ = sink.close().await;
    });
    let mut heard = Instant::now();
    loop {
        tokio::select! {
            _ = stop.changed() => {
                // `host_stop` remet lui-même la liste des membres.
                writer.abort();
                return;
            }
            _ = &mut writer => break,
            _ = tokio::time::sleep_until((heard + SILENCE).into()) => break,
            m = stream.next() => {
                heard = Instant::now();
                match m {
                    Some(Ok(Message::Text(t))) => match Msg::decode(t.as_str()) {
                        Some(Msg::Command { cmd }) => c.apply_as(&device_id, cmd),
                        Some(Msg::Ping { client_time }) => {
                            if let Some(tx) = mine.upgrade() {
                                let _ = tx.send(Msg::Pong { client_time, host_time: system_now() }.encode());
                            }
                        }
                        Some(Msg::Bye) => break,
                        _ => {}
                    },
                    Some(Ok(Message::Close(_))) | None | Some(Err(_)) => break,
                    _ => {}
                }
            }
        }
    }
    writer.abort();
    if forget_peer(&peers, &device_id, &mine) {
        change_members(&c, |s| s.members.retain(|m| m.id != device_id));
    }
}

pub fn host_stop(c: &Controller) {
    c.shared_blind_end();
    let link = c.net.lock().unwrap().take();
    if let Some(l) = link {
        let _ = l.stop.send(true);
    }
    c.st.lock().unwrap().role = Role::Solo;
    let me = c.me();
    change_members(c, |s| {
        s.members = vec![Member { is_host: true, ..me }];
        s.transport = TransportKind::Local;
    });
    (c.ui)(UiEvent::Together { status: Status::Idle });
}

// ---------- invité ----------

pub async fn join(c: &Controller, raw: &str) -> Result<(), String> {
    let info = match JoinInfo::inspect(raw) {
        unison_core::protocol::Parsed::Ok(i) => i,
        unison_core::protocol::Parsed::Outdated => return Err("Ce lien vient d'une version incompatible d'Unison".into()),
        unison_core::protocol::Parsed::Invalid => return Err("Lien de session invalide".into()),
    };
    if info.transport != TransportKind::Lan {
        return Err("Cette session utilise Nearby (Android seulement). Demande un lien réseau local.".into());
    }
    if c.net.lock().unwrap().is_some() {
        leave(c);
    }
    set_status_idle_to(c, Status::Joining);
    let (stop_tx, stop_rx) = tokio::sync::watch::channel(false);
    let (out_tx, out_rx) = unbounded_channel::<String>();
    {
        *c.net.lock().unwrap() = Some(Link { kind: Kind::Guest { out: out_tx.clone() }, stop: stop_tx, status: Status::Joining });
    }
    let first = guest_connect(c, &info, &out_tx, true).await;
    match first {
        Ok((sink_task, stream)) => {
            let ctl = c.clone();
            tokio::spawn(guest_loop(ctl, info, out_tx, out_rx, stop_rx, sink_task, stream));
            Ok(())
        }
        Err(e) => {
            *c.net.lock().unwrap() = None;
            c.st.lock().unwrap().role = Role::Solo;
            (c.ui)(UiEvent::Together { status: Status::Rejected { reason: e.clone() } });
            Err(e)
        }
    }
}

fn set_status_idle_to(c: &Controller, st: Status) {
    (c.ui)(UiEvent::Together { status: st });
}

type WsStream = futures_util::stream::SplitStream<tokio_tungstenite::WebSocketStream<tokio_tungstenite::MaybeTlsStream<TcpStream>>>;
type WsSink = futures_util::stream::SplitSink<tokio_tungstenite::WebSocketStream<tokio_tungstenite::MaybeTlsStream<TcpStream>>, Message>;

/// Ouvre la connexion, fait la poignée de main, cale l'horloge puis adopte l'état de l'hôte.
async fn guest_connect(c: &Controller, info: &JoinInfo, _out: &UnboundedSender<String>, first: bool) -> Result<(WsSink, WsStream), String> {
    let url = format!("ws://{}:{}/", info.host.clone().unwrap_or_default(), info.port.unwrap_or_default());
    let (ws, _) = tokio::time::timeout(Duration::from_secs(8), tokio_tungstenite::connect_async(url))
        .await
        .map_err(|_| "Hôte injoignable (délai dépassé)".to_string())?
        .map_err(|e| format!("Connexion impossible : {e}"))?;
    if let tokio_tungstenite::MaybeTlsStream::Plain(s) = ws.get_ref() {
        let _ = s.set_nodelay(true);
    }
    let (mut sink, mut stream) = ws.split();
    let me = c.me();
    let hello = Msg::Hello { device_id: me.id.clone(), name: me.name.clone(), color: me.color, secret: info.secret.clone(), v: PROTOCOL };
    sink.send(Message::Text(hello.encode().into())).await.map_err(|e| e.to_string())?;
    let welcome = tokio::time::timeout(Duration::from_secs(10), async {
        while let Some(m) = stream.next().await {
            if let Ok(Message::Text(t)) = m {
                return Msg::decode(t.as_str());
            }
        }
        None
    })
    .await
    .map_err(|_| "L'hôte n'a pas répondu".to_string())?;
    let snapshot = match welcome {
        Some(Msg::Welcome { snapshot, .. }) => snapshot,
        Some(Msg::Rejected { reason }) => return Err(reason),
        _ => return Err("Réponse inattendue de l'hôte".into()),
    };
    // Horloge : quelques échantillons avant de se caler sur l'ancre.
    for _ in 0..8 {
        let t0 = system_now();
        sink.send(Message::Text(Msg::Ping { client_time: t0 }.encode().into())).await.map_err(|e| e.to_string())?;
        let got = tokio::time::timeout(Duration::from_millis(600), async {
            while let Some(m) = stream.next().await {
                if let Ok(Message::Text(t)) = m {
                    match Msg::decode(t.as_str()) {
                        Some(Msg::Pong { client_time, host_time }) if client_time == t0 => return Some(host_time),
                        _ => {}
                    }
                }
            }
            None
        })
        .await
        .ok()
        .flatten();
        if let Some(h) = got {
            c.st.lock().unwrap().clock.add_sample(t0, h, system_now());
        }
        tokio::time::sleep(Duration::from_millis(60)).await;
    }
    {
        let mut st = c.st.lock().unwrap();
        st.role = Role::Guest;
        if first {
            st.snap.session_id = String::new();
        }
    }
    let name = snapshot.host_name.clone();
    c.adopt(snapshot);
    set_status(c, Status::Guest { host_name: name });
    Ok((sink, stream))
}

async fn guest_loop(
    c: Controller,
    info: JoinInfo,
    out_tx: UnboundedSender<String>,
    mut out_rx: tokio::sync::mpsc::UnboundedReceiver<String>,
    mut stop: tokio::sync::watch::Receiver<bool>,
    mut sink: WsSink,
    mut stream: WsStream,
) {
    let mut attempt = 0u32;
    loop {
        let mut ping = tokio::time::interval(PING_EVERY);
        let mut heard = Instant::now();
        let dropped = loop {
            tokio::select! {
                _ = stop.changed() => {
                    let _ = sink.send(Message::Text(Msg::Bye.encode().into())).await;
                    let _ = sink.close().await;
                    return;
                }
                _ = ping.tick() => {
                    let _ = sink.send(Message::Text(Msg::Ping { client_time: system_now() }.encode().into())).await;
                }
                // L'hôte répond à chaque ping : ce silence veut dire que la connexion est morte.
                _ = tokio::time::sleep_until((heard + SILENCE).into()) => break true,
                Some(t) = out_rx.recv() => {
                    if sink.send(Message::Text(t.into())).await.is_err() { break true; }
                }
                m = stream.next() => {
                    heard = Instant::now();
                    match m {
                        Some(Ok(Message::Text(t))) => match Msg::decode(t.as_str()) {
                            Some(Msg::State { snapshot }) => { attempt = 0; c.apply_snapshot(snapshot, true) }
                            Some(Msg::Pong { client_time, host_time }) => {
                                c.st.lock().unwrap().clock.add_sample(client_time, host_time, system_now());
                            }
                            Some(Msg::Bye) | Some(Msg::Rejected { .. }) => break true,
                            _ => {}
                        },
                        Some(Ok(Message::Close(_))) | None | Some(Err(_)) => break true,
                        _ => {}
                    }
                }
            }
        };
        if !dropped || *stop.borrow() {
            return;
        }
        // Connexion perdue : jusqu'à 6 tentatives, avec une attente qui s'allonge.
        let mut ok = false;
        set_status(&c, Status::Joining);
        while attempt < 6 {
            attempt += 1;
            tokio::select! {
                _ = stop.changed() => return,
                _ = tokio::time::sleep(Duration::from_secs(attempt as u64)) => {}
            }
            if let Ok((s, r)) = guest_connect(&c, &info, &out_tx, false).await {
                sink = s;
                stream = r;
                ok = true;
                break;
            }
        }
        if !ok {
            let was = c.net.lock().unwrap().take();
            drop(was);
            c.st.lock().unwrap().role = Role::Solo;
            let me = c.me();
            let snap = {
                let mut st = c.st.lock().unwrap();
                let mut n = st.snap.clone();
                unison_core::blind::end(&mut n);
                n.members = vec![Member { is_host: true, ..me }];
                n.transport = TransportKind::Local;
                n.version += 1;
                st.snap = n.clone();
                n
            };
            c.publish(snap);
            (c.ui)(UiEvent::Together { status: Status::Lost });
            return;
        }
    }
}

/// Detach the guest at the current host position without sending playback commands.
pub fn keep_queue(c: &Controller) -> Result<(), String> {
    let me = c.me();
    let snap = {
        let mut net = c.net.lock().unwrap();
        let mut st = c.st.lock().unwrap();
        if !matches!(net.as_ref().map(|l| &l.kind), Some(Kind::Guest { .. }))
            || !matches!(st.role, Role::Guest) || st.snap.blind.is_some() || st.snap.anchor.item.is_none()
        {
            return Err("Transfert indisponible".into());
        }
        let now = system_now();
        let mut n = st.snap.clone();
        n.anchor.position_ms = n.anchor.position_at(st.clock.host_now(now));
        n.anchor.host_time_ms = now;
        n.session_id = token(8);
        n.host_name = me.name.clone();
        n.members = vec![Member { is_host: true, ..me }];
        n.transport = TransportKind::Local;
        n.history.clear();
        n.version += 1;
        st.role = Role::Solo;
        st.snap = n.clone();
        if let Some(link) = net.take() {
            let _ = link.stop.send(true);
        }
        n
    };
    c.set_context(None);
    c.publish(snap);
    (c.ui)(UiEvent::Together { status: Status::Idle });
    Ok(())
}

pub fn leave(c: &Controller) {
    let link = c.net.lock().unwrap().take();
    let was_guest = matches!(link.as_ref().map(|l| &l.kind), Some(Kind::Guest { .. }));
    if let Some(l) = link {
        let _ = l.stop.send(true);
    }
    if was_guest {
        c.st.lock().unwrap().role = Role::Solo;
        let me = c.me();
        let snap = {
            let mut st = c.st.lock().unwrap();
            let mut n = SessionSnapshot { session_id: String::new(), host_name: me.name.clone(), members: vec![Member { is_host: true, ..me }], autoplay: st.snap.autoplay, ..Default::default() };
            n.session_id = token(8);
            n.version = st.snap.version + 1;
            st.snap = n.clone();
            n
        };
        c.publish(snap);
        (c.ui)(UiEvent::Together { status: Status::Idle });
    } else {
        host_stop(c);
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use unison_audio::Sink;

    fn host(rt: &tokio::runtime::Runtime) -> Controller {
        let me = Member { id: "host-dev".into(), name: "Hôte".into(), color: 1, is_host: true };
        Controller::start(
            crate::Config { sources: Arc::new(|_| None), me, yt_dlp: "false".into(), downloads_dir: None, sink: Sink::Discard { rate: 48_000 } },
            Arc::new(unison_library::Library::in_memory().unwrap()),
            Arc::new(|_| {}),
            rt.handle().clone(),
        )
        .unwrap()
    }

    fn members(c: &Controller) -> usize {
        c.snapshot().members.len()
    }

    /// Un invité qui se tait est retiré ; un autre qui ne fait que lire (sa bibliothèque répond aux pings) reste.
    #[test]
    fn silent_guest_is_removed() {
        let rt = tokio::runtime::Runtime::new().unwrap();
        let c = host(&rt);
        rt.block_on(async {
            let info = host_start(&c).await.unwrap();
            let url = format!("ws://127.0.0.1:{}/", info.port.unwrap());
            let mut links = vec![];
            for id in ["muet", "vivant"] {
                let (mut ws, _) = tokio_tungstenite::connect_async(&url).await.unwrap();
                let hello = Msg::Hello { device_id: id.into(), name: id.into(), color: 1, secret: info.secret.clone(), v: PROTOCOL };
                ws.send(Message::Text(hello.encode().into())).await.unwrap();
                ws.next().await.unwrap().unwrap();
                links.push(ws);
            }
            assert_eq!(members(&c), 3);
            let mut alive = links.pop().unwrap();
            let reader = tokio::spawn(async move { while let Some(Ok(_)) = alive.next().await {} });
            for _ in 0..100 {
                if members(&c) == 2 { break; }
                tokio::time::sleep(Duration::from_millis(50)).await;
            }
            tokio::time::sleep(SILENCE * 2).await;
            let ids: Vec<String> = c.snapshot().members.iter().map(|m| m.id.clone()).collect();
            assert_eq!(ids, ["host-dev", "vivant"]);
            reader.abort();
        });
    }

    /// L'hôte ne répond plus : l'invité doit s'en apercevoir et tenter de revenir.
    #[test]
    fn guest_notices_silent_host() {
        let rt = tokio::runtime::Runtime::new().unwrap();
        let guest = host(&rt);
        rt.block_on(async {
            let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let port = listener.local_addr().unwrap().port();
            let info = JoinInfo { session_id: "s".into(), secret: "k".into(), host_name: "H".into(), transport: TransportKind::Lan, host: Some("127.0.0.1".into()), port: Some(port) };
            let uri = info.to_uri();
            let server = tokio::spawn(async move {
                let (s, _) = listener.accept().await.unwrap();
                let mut ws = tokio_tungstenite::accept_async(s).await.unwrap();
                ws.next().await.unwrap().unwrap();
                let welcome = Msg::Welcome { member_id: "host-dev".into(), snapshot: SessionSnapshot::default() };
                ws.send(Message::Text(welcome.encode().into())).await.unwrap();
                for _ in 0..8 {
                    let Some(Ok(Message::Text(t))) = ws.next().await else { panic!() };
                    let Some(Msg::Ping { client_time }) = Msg::decode(t.as_str()) else { panic!() };
                    ws.send(Message::Text(Msg::Pong { client_time, host_time: client_time }.encode().into())).await.unwrap();
                }
                // Muet à partir d'ici, connexion ouverte.
                tokio::time::timeout(Duration::from_secs(20), listener.accept()).await.is_ok()
            });
            join(&guest, &uri).await.unwrap();
            assert!(server.await.unwrap(), "l'invité n'a pas tenté de revenir");
            assert!(!guest.dispatch(Cmd::Skip), "annoncé comme parti alors que la connexion est perdue");
            leave(&guest);
        });
    }
}
