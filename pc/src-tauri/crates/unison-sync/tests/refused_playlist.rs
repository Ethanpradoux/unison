//! Une playlist que le serveur refuse ne bloque pas les autres.
use std::io::{Read, Write};
use std::sync::{Arc, Mutex};
use unison_core::model::Track;
use unison_library::Library;
use unison_net::account::Account;
use unison_sync::Syncer;

/// Un compte vide qui accepte tout, sauf les playlists dont le nom contient « refus » (413).
fn server() -> (String, Arc<Mutex<Vec<String>>>) {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}", listener.local_addr().unwrap());
    let kept: Arc<Mutex<Vec<String>>> = Default::default();
    let log = kept.clone();
    std::thread::spawn(move || {
        for socket in listener.incoming() {
            let (mut socket, mut request, mut buf) = (socket.unwrap(), vec![], [0u8; 4096]);
            let (head, length) = loop {
                let n = socket.read(&mut buf).unwrap();
                request.extend_from_slice(&buf[..n]);
                if let Some(end) = request.windows(4).position(|w| w == b"\r\n\r\n") {
                    let head = String::from_utf8_lossy(&request[..end]).to_lowercase();
                    let length = head.lines().find_map(|l| l.strip_prefix("content-length: ")).map_or(0, |v| v.parse().unwrap());
                    break (head, end + 4 + length);
                }
            };
            while request.len() < length {
                let n = socket.read(&mut buf).unwrap();
                request.extend_from_slice(&buf[..n]);
            }
            let body = String::from_utf8_lossy(&request).to_string();
            let (status, answer) = if head.starts_with("get ") {
                ("200 OK", "[]")
            } else if head.starts_with("post /rpc/") {
                ("404 Not Found", "")
            } else if body.contains("refus") {
                ("413 Payload Too Large", "")
            } else {
                log.lock().unwrap().push(body);
                ("201 Created", "")
            };
            let _ = write!(socket, "HTTP/1.1 {status}\r\ncontent-length: {}\r\nconnection: close\r\n\r\n{answer}", answer.len());
        }
    });
    (url, kept)
}

#[tokio::test]
async fn a_refused_playlist_does_not_block_the_others() {
    let dir = std::env::temp_dir().join(format!("unison-refused-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    std::fs::write(dir.join("account.json"), r#"{"userId":"u","email":"b@b.fr","accessToken":"t","refreshToken":"r","expiresAt":99999999999999}"#).unwrap();
    let library = Arc::new(Library::in_memory().unwrap());
    let a = Track { id: "a".into(), title: "A".into(), artist: "X".into(), ..Default::default() };
    for name in ["refus 1", "Route", "refus 2"] {
        let pid = library.create_playlist(name).unwrap();
        library.append_to_playlist(pid, &[a.clone()]).unwrap();
    }
    let (url, kept) = server();
    let account = Arc::new(Account::with_server(dir.join("account.json"), &url, "k"));
    let sync = Syncer::with_server(account, library.clone(), dir.join("sync.json"), "pc".into(), url, "k".into());

    let mut report = sync.run().await.unwrap();
    report.refused.sort();
    assert_eq!(report.refused, ["refus 1", "refus 2"]);
    assert!(report.sent);
    assert_eq!(kept.lock().unwrap().len(), 1);
    assert_eq!(library.playlist_rows().unwrap().len(), 3, "rien n'est perdu ici");
    // Elles ne passent pas pour envoyées : l'essai suivant les représente.
    let state = std::fs::read_to_string(dir.join("sync.json")).unwrap();
    assert!(state.contains("Route") && !state.contains("refus"));
    assert_eq!(sync.run().await.unwrap().refused.len(), 2);
    let _ = std::fs::remove_dir_all(&dir);
}
