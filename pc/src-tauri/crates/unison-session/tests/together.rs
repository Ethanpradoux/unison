use std::sync::Arc;
use std::time::{Duration, Instant};
use unison_audio::Sink;
use unison_core::model::*;
use futures_util::{SinkExt, StreamExt};
use tokio_tungstenite::tungstenite::Message;
use unison_core::protocol::{Cmd, Msg, PROTOCOL};
use unison_library::Library;
use unison_session::{Config, Controller};

fn ctl(rt: &tokio::runtime::Runtime, id: &str, name: &str) -> Controller {
    Controller::start(
        Config { sources: Arc::new(|_| None), me: Member { id: id.into(), name: name.into(), color: 1, is_host: true }, yt_dlp: "false".into(), downloads_dir: None, sink: Sink::Discard { rate: 48_000 } },
        Arc::new(Library::in_memory().unwrap()),
        Arc::new(|_| {}),
        rt.handle().clone(),
    )
    .unwrap()
}

fn wait(f: impl Fn() -> bool, secs: u64) -> bool {
    let end = Instant::now() + Duration::from_secs(secs);
    while Instant::now() < end {
        if f() { return true; }
        std::thread::sleep(Duration::from_millis(50));
    }
    false
}

fn t(id: &str) -> Track {
    Track { id: id.into(), title: id.into(), artist: "x".into(), duration_ms: 200_000, ..Default::default() }
}

#[test]
fn host_and_guest_share_queue() {
    let rt = tokio::runtime::Runtime::new().unwrap();
    let host = ctl(&rt, "host-dev", "Hôte");
    let guest = ctl(&rt, "guest-dev", "Invité");
    let uri = rt.block_on(unison_session::host_start(&host)).unwrap().to_uri();
    rt.block_on(unison_session::join(&guest, &uri)).unwrap();
    assert!(wait(|| host.snapshot().members.len() == 2, 5), "l'invité n'est pas listé");
    assert!(wait(|| guest.snapshot().members.len() == 2, 5));

    // L'invité ajoute un titre : l'hôte l'applique et rediffuse.
    assert!(guest.dispatch(Cmd::AddMany { tracks: vec![t("a"), t("b"), t("c")], play_next: false, auto: false }));
    assert!(wait(|| host.snapshot().queue.len() == 2, 5), "commande non reçue par l'hôte");
    assert!(wait(|| guest.snapshot().queue.len() == 2, 5), "état non rediffusé");
    assert_eq!(host.snapshot().queue[0].added_by, "guest-dev");
    assert_eq!(guest.snapshot().anchor.item.as_ref().unwrap().track.id, "a");

    // Un nom changé pendant la session se voit chez l'invité.
    host.update_me("Salon", 7);
    assert!(wait(|| guest.snapshot().members.iter().any(|m| m.name == "Salon" && m.color == 7), 5), "nom non diffusé");
    assert_eq!(guest.snapshot().host_name, "Salon");

    // Un mauvais code est refusé.
    let guest2 = ctl(&rt, "g2", "Intrus");
    let bad = uri.replace("&k=", "&k=zzzz");
    assert!(rt.block_on(unison_session::join(&guest2, &bad)).is_err());

    // Départ de l'invité.
    unison_session::together::keep_queue(&guest).unwrap();
    let solo = guest.snapshot();
    assert_eq!(solo.members.len(), 1);
    assert_eq!(solo.anchor.item.unwrap().track.id, "a");
    assert_eq!(solo.queue, host.snapshot().queue);
    assert_ne!(solo.session_id, host.snapshot().session_id);
    assert!(unison_session::together::keep_queue(&guest).is_err());
    assert!(wait(|| host.snapshot().members.len() == 1, 5), "départ non vu");
    unison_session::host_stop(&host);
}

type Raw = tokio_tungstenite::WebSocketStream<tokio_tungstenite::MaybeTlsStream<tokio::net::TcpStream>>;

/// Connexion brute, comme celle d'une autre app : renvoie aussi la réponse de l'hôte.
async fn raw(info: &unison_core::protocol::JoinInfo, id: &str) -> (Raw, Msg) {
    let (mut ws, _) = tokio_tungstenite::connect_async(format!("ws://127.0.0.1:{}/", info.port.unwrap())).await.unwrap();
    let hello = Msg::Hello { device_id: id.into(), name: id.into(), color: 1, secret: info.secret.clone(), v: PROTOCOL };
    ws.send(Message::Text(hello.encode().into())).await.unwrap();
    let Some(Ok(Message::Text(t))) = ws.next().await else { panic!("pas de réponse") };
    let msg = Msg::decode(t.as_str()).unwrap();
    (ws, msg)
}

/// Un invité revenu par une nouvelle connexion n'est pas éjecté quand l'ancienne se termine.
#[test]
fn reconnected_guest_stays() {
    let rt = tokio::runtime::Runtime::new().unwrap();
    let host = ctl(&rt, "host-dev", "Hôte");
    rt.block_on(async {
        let info = unison_session::host_start(&host).await.unwrap();
        let (mut old, _) = raw(&info, "g").await;
        let (mut new, _) = raw(&info, "g").await;
        // L'hôte ferme lui-même l'ancienne connexion.
        let closed = tokio::time::timeout(Duration::from_secs(5), async { while let Some(Ok(_)) = old.next().await {} });
        assert!(closed.await.is_ok(), "ancienne connexion restée ouverte");
        drop(old);
        tokio::time::sleep(Duration::from_millis(200)).await;
        assert_eq!(host.snapshot().members.len(), 2, "invité éjecté");
        host.dispatch(Cmd::AddMany { tracks: vec![t("a")], play_next: false, auto: false });
        let got = tokio::time::timeout(Duration::from_secs(5), async {
            while let Some(Ok(m)) = new.next().await {
                if let Message::Text(t) = m && let Some(Msg::State { snapshot }) = Msg::decode(t.as_str()) && snapshot.anchor.item.is_some() { return true; }
            }
            false
        });
        assert_eq!(got.await, Ok(true), "la nouvelle connexion ne reçoit plus rien");
    });
    unison_session::host_stop(&host);
}

/// Un invité qui porte l'identifiant de l'hôte (app copiée) est refusé, l'hôte reste dans la liste.
#[test]
fn guest_with_host_id_is_rejected() {
    let rt = tokio::runtime::Runtime::new().unwrap();
    let host = ctl(&rt, "host-dev", "Hôte");
    let info = rt.block_on(unison_session::host_start(&host)).unwrap();
    let (_ws, reply) = rt.block_on(raw(&info, "host-dev"));
    assert!(matches!(reply, Msg::Rejected { .. }));
    let members = host.snapshot().members;
    assert!(members.len() == 1 && members[0].is_host);
    unison_session::host_stop(&host);
}
