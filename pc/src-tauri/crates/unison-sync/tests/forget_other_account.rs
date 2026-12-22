//! Effacer l'historique ne vaut pas réponse au choix de compte.
use std::sync::{Arc, Mutex};
use tokio::io::{AsyncReadExt, AsyncWriteExt};
use unison_core::model::Track;
use unison_library::Library;
use unison_net::account::Account;
use unison_sync::Syncer;

#[tokio::test]
async fn clearing_history_does_not_choose_for_the_user() {
    let dir = std::env::temp_dir().join(format!("unison-forget-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    std::fs::write(
        dir.join("account.json"),
        r#"{"userId":"user-b","email":"b@b.fr","accessToken":"t","refreshToken":"r","expiresAt":99999999999999}"#,
    )
    .unwrap();
    std::fs::write(dir.join("sync.json"), r#"{"userId":"user-a"}"#).unwrap();

    let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
    let server = format!("http://{}", listener.local_addr().unwrap());
    let seen: Arc<Mutex<Vec<String>>> = Default::default();
    let log = seen.clone();
    tokio::spawn(async move {
        while let Ok((mut s, _)) = listener.accept().await {
            let mut req = Vec::new();
            let mut buf = [0u8; 4096];
            loop {
                let n = s.read(&mut buf).await.unwrap_or(0);
                req.extend_from_slice(&buf[..n]);
                let text = String::from_utf8_lossy(&req).to_string();
                if let Some((head, body)) = text.split_once("\r\n\r\n") {
                    let len = head.lines().find_map(|l| l.to_lowercase().strip_prefix("content-length: ").map(|v| v.parse::<usize>().unwrap())).unwrap_or(0);
                    if body.len() >= len || n == 0 {
                        let first = head.lines().next().unwrap_or("").to_string();
                        if first.starts_with("DELETE") || (first.starts_with("POST") && !first.contains("/rpc/")) {
                            log.lock().unwrap().push(format!("{first} {body}"));
                        }
                        break;
                    }
                }
                if n == 0 { break; }
            }
            let _ = s.write_all(b"HTTP/1.1 200 OK\r\ncontent-type: application/json\r\ncontent-length: 2\r\nconnection: close\r\n\r\n[]").await;
        }
    });

    let library = Arc::new(Library::in_memory().unwrap());
    let a = Track { id: "secret-de-a".into(), title: "A".into(), artist: "X".into(), duration_ms: 200_000, ..Default::default() };
    library.add_favorites(&[a.clone()]).unwrap();
    let pid = library.create_playlist("Playlist de A").unwrap();
    library.append_to_playlist(pid, &[a]).unwrap();
    let account = Arc::new(Account::with_server(dir.join("account.json"), &server, "k"));
    let sync = Syncer::with_server(account, library, dir.join("sync.json"), "pc".into(), server, "k".into());

    assert!(sync.run().await.unwrap().other_account);
    assert!(seen.lock().unwrap().is_empty());

    let _ = sync.forget_plays().await;
    let sent = seen.lock().unwrap().clone();
    assert!(sent.is_empty(), "envoyé au compte B sans son accord :\n{}", sent.join("\n"));
    assert!(sync.other_account().await);
}
