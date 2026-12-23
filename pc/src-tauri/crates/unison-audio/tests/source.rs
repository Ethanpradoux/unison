use std::io::{Read, Seek, SeekFrom, Write};
use std::sync::{Arc, Mutex};
use unison_audio::source::{HttpSource, Link};

/// Un faux serveur qui sert `data` par tranches, et note les débuts demandés.
fn server(data: Arc<Vec<u8>>) -> (String, Arc<Mutex<Vec<usize>>>) {
    let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
    let url = format!("http://{}/a", listener.local_addr().unwrap());
    let asked: Arc<Mutex<Vec<usize>>> = Default::default();
    let log = asked.clone();
    std::thread::spawn(move || {
        for socket in listener.incoming() {
            let (mut socket, data, log) = (socket.unwrap(), data.clone(), log.clone());
            std::thread::spawn(move || {
                let mut request = vec![];
                let mut buf = [0u8; 1024];
                while !request.windows(4).any(|w| w == b"\r\n\r\n") {
                    let n = socket.read(&mut buf).unwrap();
                    if n == 0 {
                        return;
                    }
                    request.extend_from_slice(&buf[..n]);
                }
                let request = String::from_utf8_lossy(&request).to_lowercase();
                let range = request.lines().find_map(|l| l.strip_prefix("range: bytes=")).unwrap();
                let (a, b) = range.trim().split_once('-').unwrap();
                let (a, b) = (a.parse::<usize>().unwrap(), b.parse::<usize>().unwrap().min(data.len() - 1));
                log.lock().unwrap().push(a);
                // « /refused » ne donne que le début, comme une adresse que YouTube finit par refuser.
                if request.starts_with("get /refused") && a > 0 {
                    let _ = socket.write_all(b"HTTP/1.1 403 Forbidden\r\ncontent-length: 0\r\nconnection: close\r\n\r\n");
                    return;
                }
                let head = format!("HTTP/1.1 206 Partial Content\r\ncontent-range: bytes {a}-{b}/{}\r\ncontent-length: {}\r\nconnection: close\r\n\r\n", data.len(), b - a + 1);
                // « /cut » s'arrête au milieu de chaque tranche ; « /stalled » se tait après 100 Ko de la deuxième.
                let end = if request.starts_with("get /cut") { a + (b - a) / 2 } else if request.starts_with("get /stalled") && a > 0 { a + 100 * 1024 } else { b };
                let _ = socket.write_all(head.as_bytes()).and_then(|_| socket.write_all(&data[a..=end]));
                if request.starts_with("get /stalled") {
                    let _ = socket.read(&mut buf);
                }
            });
        }
    });
    (url, asked)
}

fn sample(len: usize) -> Arc<Vec<u8>> {
    Arc::new((0..len).map(|i| (i % 251) as u8).collect())
}

fn read_at(source: &mut HttpSource, at: usize, len: usize) -> Vec<u8> {
    source.seek(SeekFrom::Start(at as u64)).unwrap();
    let mut out = vec![0; len];
    source.read_exact(&mut out).unwrap();
    out
}

#[test]
fn a_track_is_downloaded_once_and_read_from_memory() {
    let data = sample(5 * 1024 * 1024);
    let (url, asked) = server(data.clone());
    let mut source = HttpSource::open(url, vec![], None).unwrap();
    let mut all = vec![];
    source.read_to_end(&mut all).unwrap();
    assert_eq!(all, *data);
    // Un saut en arrière puis en avant ne redemande rien.
    let requests = asked.lock().unwrap().len();
    assert_eq!(read_at(&mut source, 100, 50), data[100..150]);
    assert_eq!(read_at(&mut source, 4_000_000, 50), data[4_000_000..4_000_050]);
    assert_eq!(asked.lock().unwrap().len(), requests);
    assert_eq!(*asked.lock().unwrap(), vec![0, 256 * 1024, 256 * 1024 + 2 * 1024 * 1024, 256 * 1024 + 4 * 1024 * 1024]);
}

#[test]
fn a_far_jump_does_not_wait_for_everything_before_it() {
    let data = sample(12 * 1024 * 1024);
    let (url, asked) = server(data.clone());
    let mut source = HttpSource::open(url, vec![], None).unwrap();
    let far = 11 * 1024 * 1024;
    assert_eq!(read_at(&mut source, far, 1000), data[far..far + 1000]);
    assert!(asked.lock().unwrap().contains(&far) || asked.lock().unwrap().len() > 5, "demandé directement, ou déjà arrivé");
}

#[test]
fn a_refused_address_is_replaced_without_losing_the_place() {
    let data = sample(5 * 1024 * 1024);
    let (url, _) = server(data.clone());
    let link = |url: String| Link { url, headers: vec![], len: Some(data.len() as u64) };
    let good = link(url.clone());
    let renewed: Arc<Mutex<usize>> = Default::default();
    let count = renewed.clone();
    let renew = Arc::new(move || {
        *count.lock().unwrap() += 1;
        Some(good.clone())
    });
    let refused = link(url.replace("/a", "/refused"));
    let mut source = HttpSource::open_renewable(refused, Some(renew)).unwrap();
    let mut all = vec![];
    source.read_to_end(&mut all).unwrap();
    assert!(all == *data);
    assert_eq!(*renewed.lock().unwrap(), 1);
}

#[test]
fn a_refusal_without_a_way_out_is_an_error() {
    let data = sample(1024 * 1024);
    let (url, _) = server(data);
    let mut source = HttpSource::open(url.replace("/a", "/refused"), vec![], None).unwrap();
    assert!(source.read_to_end(&mut vec![]).is_err());
}

#[test]
fn a_cut_connection_continues_where_it_stopped() {
    let data = sample(3 * 1024 * 1024);
    let (url, _) = server(data.clone());
    let mut source = HttpSource::open(url.replace("/a", "/cut"), vec![], Some(data.len() as u64)).unwrap();
    let mut all = vec![];
    source.read_to_end(&mut all).unwrap();
    assert!(all == *data);
}

/// Sur un réseau lent, ce qui est déjà arrivé se joue sans attendre la fin de la tranche.
#[test]
fn received_bytes_are_readable_before_the_end_of_the_chunk() {
    let data = sample(5 * 1024 * 1024);
    let (url, _) = server(data.clone());
    let mut source = HttpSource::open(url.replace("/a", "/stalled"), vec![], None).unwrap();
    let start = std::time::Instant::now();
    let at = 256 * 1024;
    assert_eq!(read_at(&mut source, at, 90_000), data[at..at + 90_000]);
    assert!(start.elapsed().as_secs() < 20, "a attendu toute la tranche");
}
