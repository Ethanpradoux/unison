use super::*;
use base64::{Engine, engine::general_purpose::URL_SAFE_NO_PAD};
use flate2::{
    Compression,
    read::{DeflateDecoder, DeflateEncoder},
};
use std::io::Read;
use unison_core::{model::SessionSnapshot, protocol::Cmd};
use unison_sync::remote::{Player, Remote};

pub fn quiz(data: &str, card: Option<&Value>) -> ResultValue {
    if let Some(card) = card {
        let bytes = serde_json::to_vec(card)?;
        if bytes.len() > 8192 {
            return Err("Résumé trop volumineux".into());
        }
        let mut packed = Vec::new();
        DeflateEncoder::new(bytes.as_slice(), Compression::best()).read_to_end(&mut packed)?;
        let text = URL_SAFE_NO_PAD.encode(packed);
        if text.len() > 6144 {
            return Err("Lien trop long".into());
        }
        return Ok(json!(format!("unison://wrapped?d={text}")));
    }
    if data.len() > 6144 {
        return Err("Lien trop long".into());
    }
    let bytes = URL_SAFE_NO_PAD.decode(data)?;
    let mut raw = Vec::new();
    DeflateDecoder::new(bytes.as_slice())
        .take(8193)
        .read_to_end(&mut raw)?;
    if raw.len() > 8192 {
        return Err("Résumé trop volumineux".into());
    }
    let card: Value = serde_json::from_slice(&raw)?;
    if card.get("v").is_some_and(|v| v != 1) {
        return Err("Version inconnue".into());
    }
    Ok(card)
}

pub struct Phone {
    pub ctl: Controller,
}
impl Player for Phone {
    fn playing(&self) -> Option<unison_sync::resume::Playing> {
        let anchor = self.snapshot()?.anchor;
        Some(unison_sync::resume::Playing {
            track: anchor.item?.track,
            position_ms: anchor.position_ms,
            playing: anchor.playing,
        })
    }
    fn perform(&self, action: unison_sync::remote::Action) {
        use unison_sync::remote::Action;
        self.apply(match action {
            Action::Play => Cmd::Resume,
            Action::Pause => Cmd::Pause,
            Action::Next => Cmd::Skip,
            Action::Previous => Cmd::Previous,
            Action::Seek { position_ms } => Cmd::Seek { position_ms },
        })
    }
    fn snapshot(&self) -> Option<SessionSnapshot> {
        if !self.mine() {
            return None;
        }
        let mut s = self.ctl.snapshot();
        s.anchor.position_ms = s.anchor.position_at(self.ctl.host_now()).max(0);
        s.anchor.host_time_ms = 0;
        Some(s)
    }
    fn apply(&self, cmd: Cmd) {
        if self.mine() {
            self.ctl.dispatch(cmd);
        }
    }
    fn take(&self, s: SessionSnapshot) {
        if self.mine() {
            self.ctl.take(s)
        }
    }
    fn mirror(&self, _: Option<&SessionSnapshot>) {
        CHANGED.store(true, Ordering::Release)
    }
    fn mine(&self) -> bool {
        !self.ctl.snapshot().shared() && !self.ctl.in_blind_test()
    }
}

pub fn route(remote: &Remote, c: &Controller, cmd: Cmd) -> ResultValue {
    if let Some(device) = remote.target() {
        let local = |t: &Track| unison_library::local::is_local(&t.id);
        match &cmd {
            Cmd::Add { track, .. } if local(track) => {
                return Err("Fichier disponible sur cet iPhone uniquement".into());
            }
            Cmd::PlayAll { tracks, .. } | Cmd::AddMany { tracks, .. }
                if tracks.iter().any(local) =>
            {
                return Err("Choisis cet iPhone pour les fichiers locaux".into());
            }
            _ => remote.send_cmd(&device, cmd),
        }
    } else {
        return Ok(json!(c.dispatch(cmd)));
    }
    Ok(json!(true))
}

pub static REFRESH: AtomicBool = AtomicBool::new(false);
pub static AUTO: AtomicBool = AtomicBool::new(false);
pub async fn automatic() {
    let s = STATE.get().unwrap();
    let mut last = None;
    let mut periodic = tokio::time::interval(std::time::Duration::from_secs(300));
    periodic.tick().await;
    loop {
        let rev = s.db.revision();
        if AUTO.load(Ordering::Acquire) && last != Some(rev) && s.account.user_id().await.is_some()
        {
            match s.sync.run().await {
                Ok(report) => {
                    if report.other_account {
                        *ERROR.lock().unwrap() = Some(
                            "Bibliothèque liée à un autre compte. Synchronisation suspendue."
                                .into(),
                        );
                    }
                    if report.sent {
                        s.remote.announce_changed()
                    }
                    REFRESH.store(true, Ordering::Release);
                    last = Some(rev);
                }
                Err(_) => tokio::time::sleep(std::time::Duration::from_secs(30)).await,
            }
        }
        tokio::select! {
            _=s.remote.changed.notified()=>last=None,
            _=periodic.tick()=>last=None,
            _=tokio::time::sleep(std::time::Duration::from_secs(3))=>{}
        }
    }
}

#[test]
fn wrapped_link() {
    let card = json!({"n":"Été","p":"2026-03","a":["Björk"]});
    let url = quiz("", Some(&card)).unwrap();
    let data = url
        .as_str()
        .unwrap()
        .strip_prefix("unison://wrapped?d=")
        .unwrap();
    assert_eq!(quiz(data, None).unwrap(), card);
    assert!(quiz(&"x".repeat(6145), None).is_err());
    let future = quiz("", Some(&json!({"v":2}))).unwrap();
    assert!(quiz(future.as_str().unwrap().split('=').last().unwrap(), None).is_err());
}
