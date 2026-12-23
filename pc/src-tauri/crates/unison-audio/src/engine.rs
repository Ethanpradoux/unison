use crate::resample::Resampler;
use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{FromSample, SizedSample};
use std::collections::VecDeque;
use std::io::{Read, Seek, SeekFrom};
use std::sync::atomic::{AtomicBool, AtomicU32, AtomicU64, Ordering};
use std::sync::mpsc::{self, Receiver, RecvTimeoutError, Sender};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};
use symphonia::core::audio::SampleBuffer;
use symphonia::core::codecs::{CODEC_TYPE_NULL, Decoder, DecoderOptions};
use symphonia::core::errors::Error as SymError;
use symphonia::core::formats::{FormatOptions, FormatReader, SeekMode, SeekTo};
use symphonia::core::io::{MediaSource, MediaSourceStream};
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;
use symphonia::core::units::Time;
use unison_core::bass_boost::BassBoost;

pub type Opener = Arc<dyn Fn(&str) -> Result<Box<dyn MediaSource>, String> + Send + Sync>;

#[derive(Debug, Clone, PartialEq)]
pub enum Event {
    Loading { token: u64 },
    /// Le titre `token` est celui qu'on entend (début de lecture ou enchaînement sans coupure).
    Started { token: u64 },
    /// Le dernier titre est allé au bout, sans suivant préparé.
    Ended { token: u64 },
    Error { token: u64, message: String },
    /// On voudrait jouer, mais aucune sortie audio ne répond. La lecture reprendra dès qu'il y en aura une.
    NoOutput { message: String },
}

pub enum Sink {
    Device,
    /// Consomme en temps réel sans rien jouer (tests).
    Discard { rate: u32 },
}

const TARGET_MS: u64 = 300;
/// Attente maximale du fil de décodage quand rien ne bouge (il est réveillé par chaque commande).
const IDLE_WAIT: Duration = Duration::from_millis(250);

/// Attente entre deux essais d'ouverture de la sortie audio.
const OUTPUT_RETRY: Duration = if cfg!(test) { Duration::from_millis(50) } else { Duration::from_secs(2) };

/// Sortie ouverte : elle se ferme quand on la lâche.
type Output = Sender<()>;
/// À appeler quand la sortie ouverte ne marche plus.
type Lost = Box<dyn Fn(String) + Send>;
/// Ouvre une sortie et donne sa fréquence.
type OpenOutput = Box<dyn FnMut(Arc<Shared>, Lost) -> Result<(Output, u32), String> + Send>;

struct Point {
    abs: u64,
    token: u64,
    media_ms: f64,
    speed: f32,
}

#[derive(Default)]
struct Inner {
    buf: VecDeque<f32>,
    pushed: u64,
    played: u64,
    points: VecDeque<Point>,
}

struct Shared {
    inner: Mutex<Inner>,
    playing: AtomicBool,
    volume: AtomicU32,
    latency_us: AtomicU64,
    rate: AtomicU32,
}

impl Shared {
    fn flush(&self) {
        let mut i = self.inner.lock().unwrap();
        i.buf.clear();
        i.pushed = i.played;
        i.points.clear();
    }
}

/// Remplit `data` (entrelacé, `ch` canaux) depuis le tampon ; `gain` est le gain courant (rampe anti-clic).
fn fill(shared: &Shared, data: &mut [f32], ch: usize, gain: &mut f32) {
    data.iter_mut().for_each(|v| *v = 0.0);
    let Ok(mut inner) = shared.inner.try_lock() else { return };
    let playing = shared.playing.load(Ordering::Relaxed);
    let vol = f32::from_bits(shared.volume.load(Ordering::Relaxed));
    let target = if playing { vol } else { 0.0 };
    let step = 1.0 / (0.010 * shared.rate.load(Ordering::Relaxed).max(1) as f32);
    let frames = data.len() / ch;
    let mut n = 0;
    for f in 0..frames {
        if !playing && *gain <= 0.0 {
            break;
        }
        if inner.buf.len() < 2 {
            break;
        }
        *gain += (target - *gain).clamp(-step, step);
        let l = inner.buf.pop_front().unwrap() * *gain;
        let r = inner.buf.pop_front().unwrap() * *gain;
        if ch == 1 {
            data[f] = (l + r) * 0.5;
        } else {
            data[f * ch] = l;
            data[f * ch + 1] = r;
        }
        n += 1;
    }
    inner.played += n as u64;
}

fn build_stream<T: SizedSample + FromSample<f32> + Send + 'static>(
    device: &cpal::Device,
    config: &cpal::StreamConfig,
    shared: Arc<Shared>,
    lost: Lost,
) -> Result<cpal::Stream, String> {
    let mut told = false;
    let ch = config.channels as usize;
    let mut scratch: Vec<f32> = vec![];
    let mut gain = 0.0f32;
    device
        .build_output_stream(
            config,
            move |data: &mut [T], info: &cpal::OutputCallbackInfo| {
                scratch.resize(data.len(), 0.0);
                fill(&shared, &mut scratch, ch, &mut gain);
                for (o, s) in data.iter_mut().zip(scratch.iter()) {
                    *o = T::from_sample(*s);
                }
                let ts = info.timestamp();
                if let Some(d) = ts.playback.duration_since(&ts.callback) {
                    shared.latency_us.store(d.as_micros() as u64, Ordering::Relaxed);
                }
            },
            move |e| {
                if told {
                    // Certaines sorties répètent l'erreur en boucle jusqu'à leur fermeture.
                    std::thread::sleep(Duration::from_millis(50));
                } else {
                    told = true;
                    lost(e.to_string());
                }
            },
            None,
        )
        .map_err(|e| e.to_string())
}

struct Prepared {
    token: u64,
    reader: Box<dyn FormatReader>,
    decoder: Box<dyn Decoder>,
    track_id: u32,
    rate: u32,
    time_base: Option<symphonia::core::units::TimeBase>,
}

struct Active {
    token: u64,
    reader: Box<dyn FormatReader>,
    decoder: Box<dyn Decoder>,
    track_id: u32,
    rate: u32,
    resampler: Resampler,
    media_ms: f64,
    time_base: Option<symphonia::core::units::TimeBase>,
    sample_buf: Option<SampleBuffer<f32>>,
}

enum Msg {
    Play { token: u64, track_id: String, start_ms: u64 },
    Preload { token: u64, track_id: String },
    CancelPreload,
    Seek(u64),
    Speed(f32),
    Bass(usize),
    Stop,
    Prepared(Box<Prepared>),
    OpenFailed { token: u64, message: String },
    /// Lecture reprise ou mise en pause : réveille le fil s'il attendait sans rien à faire.
    Wake,
    /// La sortie numéro `id` ne marche plus (casque débranché, veille…).
    OutputLost { id: u64, message: String },
    /// Rouvre la sortie, même si elle n'a signalé aucune erreur.
    ReopenOutput,
}

/// La source, telle que le décodeur la voit pendant l'ouverture : « sans déplacement ».
///
/// Sinon son lecteur MP4 parcourt tout le fichier avant de rendre la main, donc le télécharge en entier avant la
/// première note. Une fois ouvert, on rend le déplacement, pour le curseur.
struct Opening {
    inner: Box<dyn MediaSource>,
    seekable: Arc<AtomicBool>,
}

impl Read for Opening {
    fn read(&mut self, buf: &mut [u8]) -> std::io::Result<usize> {
        self.inner.read(buf)
    }
}

impl Seek for Opening {
    fn seek(&mut self, from: SeekFrom) -> std::io::Result<u64> {
        self.inner.seek(from)
    }
}

impl MediaSource for Opening {
    fn is_seekable(&self) -> bool {
        self.seekable.load(Ordering::Relaxed) && self.inner.is_seekable()
    }
    fn byte_len(&self) -> Option<u64> {
        self.inner.byte_len()
    }
}

/// Vrai pour un MP4 dont l'index (`moov`) précède le son : lui seul se lit sans revenir en arrière.
fn index_first(src: &mut dyn MediaSource) -> std::io::Result<bool> {
    let mut head = Vec::new();
    Read::take(&mut *src, 64 * 1024).read_to_end(&mut head)?;
    src.seek(SeekFrom::Start(0))?;
    let mut at = 0;
    while let Some(atom) = head.get(at..at + 8) {
        let size = u32::from_be_bytes([atom[0], atom[1], atom[2], atom[3]]) as usize;
        match &atom[4..] {
            b"moov" => return Ok(head.get(4..8) == Some(b"ftyp")),
            b"mdat" | b"moof" => break,
            _ if size < 8 => break,
            _ => at += size,
        }
    }
    Ok(false)
}

fn open_track(opener: &Opener, token: u64, id: &str) -> Result<Prepared, String> {
    let mut src = opener(id)?;
    let streamed = src.is_seekable() && index_first(src.as_mut()).map_err(|e| format!("lecture impossible : {e}"))?;
    let seekable = Arc::new(AtomicBool::new(!streamed));
    let src = Box::new(Opening { inner: src, seekable: seekable.clone() });
    let mss = MediaSourceStream::new(src, Default::default());
    let probed = symphonia::default::get_probe()
        .format(&Hint::new(), mss, &FormatOptions { enable_gapless: true, ..Default::default() }, &MetadataOptions::default())
        .map_err(|e| format!("format non reconnu : {e}"))?;
    let reader = probed.format;
    seekable.store(true, Ordering::Relaxed);
    let track = reader
        .tracks()
        .iter()
        .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
        .ok_or("aucune piste audio")?;
    let decoder = symphonia::default::get_codecs()
        .make(&track.codec_params, &DecoderOptions::default())
        .map_err(|e| format!("codec non supporté : {e}"))?;
    let rate = track.codec_params.sample_rate.ok_or("fréquence inconnue")?;
    Ok(Prepared { token, track_id: track.id, rate, time_base: track.codec_params.time_base, reader, decoder })
}

struct Worker {
    shared: Arc<Shared>,
    events: Sender<Event>,
    opener: Opener,
    tx: Sender<Msg>,
    rate: u32,
    speed: f64,
    bass: BassBoost,
    active: Option<Active>,
    next: Option<Prepared>,
    want_play: Option<(u64, u64)>,
    next_token: Option<u64>,
    finished: Option<u64>,
    last_reported: Option<u64>,
    open_output: OpenOutput,
    output: Option<Output>,
    /// Numéro de la sortie en cours, pour ignorer les erreurs d'une ancienne.
    output_id: u64,
    retry_at: Instant,
    output_error: String,
    told_no_output: bool,
    bass_level: usize,
}

impl Worker {
    /// Ouvre la sortie si elle manque : au démarrage, après une perte, puis à intervalles tant que rien ne répond.
    fn ensure_output(&mut self) {
        let playing = self.shared.playing.load(Ordering::Relaxed);
        if self.output.is_none() && Instant::now() >= self.retry_at {
            self.retry_at = Instant::now() + OUTPUT_RETRY;
            self.output_id += 1;
            let (id, tx) = (self.output_id, self.tx.clone());
            let lost: Lost = Box::new(move |message| {
                let _ = tx.send(Msg::OutputLost { id, message });
            });
            match (self.open_output)(self.shared.clone(), lost) {
                Ok((out, rate)) => {
                    self.output = Some(out);
                    self.told_no_output = false;
                    self.set_rate(rate);
                }
                Err(e) => self.output_error = e,
            }
        }
        if self.output.is_none() && playing && !self.told_no_output {
            self.told_no_output = true;
            let _ = self.events.send(Event::NoOutput { message: self.output_error.clone() });
        }
    }

    /// La nouvelle sortie a une autre fréquence : le titre reprend où on l'entendait, converti pour elle.
    fn set_rate(&mut self, rate: u32) {
        if rate == self.rate {
            return;
        }
        let heard = position(&self.shared);
        self.rate = rate;
        self.bass = BassBoost::new(rate, 2);
        self.bass.set_level(self.bass_level);
        self.shared.flush();
        self.shared.rate.store(rate, Ordering::Relaxed);
        if let Some(a) = &mut self.active {
            a.resampler = Resampler::new(a.rate, rate);
            let ms = heard.filter(|(t, _)| *t == a.token).map_or(0, |(_, ms)| ms.max(0) as u64);
            self.handle(Msg::Seek(ms));
        }
    }

    fn spawn_open(&self, token: u64, id: String) {
        let (opener, tx) = (self.opener.clone(), self.tx.clone());
        std::thread::spawn(move || {
            let msg = match open_track(&opener, token, &id) {
                Ok(p) => Msg::Prepared(Box::new(p)),
                Err(message) => Msg::OpenFailed { token, message },
            };
            let _ = tx.send(msg);
        });
    }

    fn handle(&mut self, m: Msg) {
        match m {
            Msg::Play { token, track_id, start_ms } => {
                self.shared.flush();
                self.active = None;
                self.next = None;
                self.next_token = None;
                self.finished = None;
                self.last_reported = None;
                self.want_play = Some((token, start_ms));
                let _ = self.events.send(Event::Loading { token });
                self.spawn_open(token, track_id);
            }
            Msg::Preload { token, track_id } => {
                self.next = None;
                self.next_token = Some(token);
                self.spawn_open(token, track_id);
            }
            Msg::CancelPreload => {
                self.next = None;
                self.next_token = None;
            }
            Msg::Prepared(p) => {
                if let Some((t, start)) = self.want_play.filter(|(t, _)| *t == p.token) {
                    self.want_play = None;
                    let _ = t;
                    self.activate(*p, start);
                } else if Some(p.token) == self.next_token {
                    if self.active.is_none() && self.finished.is_some() {
                        self.next_token = None;
                        self.finished = None;
                        self.activate(*p, 0);
                    } else {
                        self.next = Some(*p);
                    }
                }
            }
            Msg::Wake => {}
            Msg::OpenFailed { token, message } => {
                if self.want_play.is_some_and(|(t, _)| t == token) {
                    self.want_play = None;
                    let _ = self.events.send(Event::Error { token, message });
                } else if self.next_token == Some(token) {
                    self.next_token = None;
                    let _ = self.events.send(Event::Error { token, message });
                }
            }
            Msg::Seek(ms) => {
                if let Some(mut a) = self.active.take() {
                    self.shared.flush();
                    match seek_active(&mut a, ms) {
                        Ok(()) => self.push_point(&a),
                        Err(e) => {
                            let _ = self.events.send(Event::Error { token: a.token, message: e });
                        }
                    }
                    self.active = Some(a);
                } else if let Some((_, start)) = &mut self.want_play {
                    // Titre encore en chargement : il partira de là.
                    *start = ms;
                }
            }
            Msg::Speed(s) => self.speed = s as f64,
            Msg::Bass(l) => {
                self.bass_level = l;
                self.bass.set_level(l);
            }
            Msg::OutputLost { id, message } => {
                if id == self.output_id {
                    eprintln!("[audio] {message}");
                    self.output = None;
                    self.output_error = message;
                }
            }
            Msg::ReopenOutput => {
                self.output = None;
                self.retry_at = Instant::now();
            }
            Msg::Stop => {
                self.shared.flush();
                self.active = None;
                self.next = None;
                self.next_token = None;
                self.want_play = None;
                self.finished = None;
                self.last_reported = None;
            }
        }
    }

    fn push_point(&self, a: &Active) {
        let mut i = self.shared.inner.lock().unwrap();
        let abs = i.pushed;
        i.points.push_back(Point { abs, token: a.token, media_ms: a.media_ms, speed: self.speed as f32 });
    }

    fn activate(&mut self, p: Prepared, start_ms: u64) {
        let mut a = Active {
            token: p.token,
            reader: p.reader,
            decoder: p.decoder,
            track_id: p.track_id,
            rate: p.rate,
            resampler: Resampler::new(p.rate, self.rate),
            media_ms: 0.0,
            time_base: p.time_base,
            sample_buf: None,
        };
        if start_ms > 0 {
            if let Err(e) = seek_active(&mut a, start_ms) {
                let _ = self.events.send(Event::Error { token: a.token, message: e });
            }
        }
        self.push_point(&a);
        self.active = Some(a);
    }

    /// Rien ne bouge : en pause (le tampon est plein), ou plus rien à décoder ni à entendre.
    fn idle(&self) -> bool {
        if self.finished.is_some() {
            return false;
        }
        if !self.shared.playing.load(Ordering::Relaxed) {
            return true;
        }
        let i = self.shared.inner.lock().unwrap();
        self.active.is_none() && i.played >= i.pushed
    }

    fn buffered_frames(&self) -> u64 {
        (self.shared.inner.lock().unwrap().buf.len() / 2) as u64
    }

    fn pump(&mut self) {
        let target = self.rate as u64 * TARGET_MS / 1000;
        while self.active.is_some() && self.buffered_frames() < target {
            let a = self.active.as_mut().unwrap();
            let packet = match a.reader.next_packet() {
                Ok(p) => p,
                Err(SymError::IoError(e)) if e.kind() == std::io::ErrorKind::UnexpectedEof => {
                    self.finish_active();
                    return;
                }
                Err(SymError::ResetRequired) => {
                    self.finish_active();
                    return;
                }
                Err(e) => {
                    let token = a.token;
                    self.active = None;
                    let _ = self.events.send(Event::Error { token, message: e.to_string() });
                    self.finished = Some(token);
                    return;
                }
            };
            if packet.track_id() != a.track_id {
                continue;
            }
            let decoded = match a.decoder.decode(&packet) {
                Ok(d) => d,
                Err(SymError::DecodeError(_)) => continue,
                Err(e) => {
                    let token = a.token;
                    self.active = None;
                    let _ = self.events.send(Event::Error { token, message: e.to_string() });
                    self.finished = Some(token);
                    return;
                }
            };
            let spec = *decoded.spec();
            let ch = spec.channels.count().max(1);
            if a.sample_buf.as_ref().is_none_or(|b| b.capacity() < decoded.capacity() * ch) {
                a.sample_buf = Some(SampleBuffer::<f32>::new(decoded.capacity() as u64, spec));
            }
            let sb = a.sample_buf.as_mut().unwrap();
            sb.copy_interleaved_ref(decoded);
            let frames: Vec<[f32; 2]> = sb
                .samples()
                .chunks_exact(ch)
                .map(|c| if ch == 1 { [c[0], c[0]] } else { [c[0], c[1]] })
                .collect();
            let media_before = a.media_ms;
            a.media_ms += frames.len() as f64 * 1000.0 / a.rate as f64;
            let mut out: Vec<f32> = Vec::with_capacity(frames.len() * 2 + 16);
            a.resampler.process(&frames, self.speed, &mut out);
            self.bass.process(&mut out);
            let mut i = self.shared.inner.lock().unwrap();
            let abs = i.pushed;
            i.points.push_back(Point { abs, token: a.token, media_ms: media_before, speed: self.speed as f32 });
            i.pushed += (out.len() / 2) as u64;
            i.buf.extend(out);
        }
    }

    fn finish_active(&mut self) {
        let Some(a) = self.active.take() else { return };
        if let Some(next) = self.next.take() {
            self.next_token = None;
            self.activate(next, 0);
        } else {
            self.finished = Some(a.token);
        }
    }

    fn report(&mut self) {
        let mut i = self.shared.inner.lock().unwrap();
        let played = i.played;
        let cur = i.points.iter().rev().find(|p| p.abs <= played).map(|p| p.token);
        // On ne garde que le dernier point passé et les suivants.
        while i.points.len() > 1 && i.points.get(1).is_some_and(|p| p.abs <= played) {
            i.points.pop_front();
        }
        let drained = i.played >= i.pushed;
        drop(i);
        if let Some(t) = cur {
            if self.last_reported != Some(t) {
                self.last_reported = Some(t);
                let _ = self.events.send(Event::Started { token: t });
            }
        }
        if let Some(t) = self.finished {
            if drained && self.active.is_none() && self.last_reported == Some(t) {
                self.finished = None;
                self.last_reported = None;
                let _ = self.events.send(Event::Ended { token: t });
            }
        }
    }
}

fn seek_active(a: &mut Active, ms: u64) -> Result<(), String> {
    let t = Time::from(ms as f64 / 1000.0);
    let seeked = a
        .reader
        .seek(SeekMode::Accurate, SeekTo::Time { time: t, track_id: Some(a.track_id) })
        .map_err(|e| format!("saut impossible : {e}"))?;
    a.decoder.reset();
    a.resampler.reset();
    a.media_ms = match a.time_base {
        Some(tb) => {
            let t = tb.calc_time(seeked.actual_ts);
            (t.seconds as f64 + t.frac) * 1000.0
        }
        None => ms as f64,
    };
    Ok(())
}

pub struct Engine {
    tx: Sender<Msg>,
    shared: Arc<Shared>,
}

impl Engine {
    /// Démarre même sans sortie audio : elle est ouverte dès qu'il y en a une.
    pub fn start(opener: Opener, events: Sender<Event>, sink: Sink) -> Result<Engine, String> {
        Self::with_output(opener, events, match sink {
            Sink::Device => Box::new(open_device),
            Sink::Discard { rate } => Box::new(move |shared, _| Ok(discard(shared, rate))),
        })
    }

    fn with_output(opener: Opener, events: Sender<Event>, open_output: OpenOutput) -> Result<Engine, String> {
        let shared = Arc::new(Shared {
            inner: Mutex::new(Inner::default()),
            playing: AtomicBool::new(false),
            volume: AtomicU32::new(1.0f32.to_bits()),
            latency_us: AtomicU64::new(0),
            rate: AtomicU32::new(48_000),
        });
        let (tx, rx) = mpsc::channel::<Msg>();
        let (sh, txc) = (shared.clone(), tx.clone());
        std::thread::Builder::new()
            .name("unison-audio".into())
            .spawn(move || {
                let rate = sh.rate.load(Ordering::Relaxed);
                let mut w = Worker {
                    shared: sh,
                    events,
                    opener,
                    tx: txc,
                    rate,
                    speed: 1.0,
                    bass: BassBoost::new(rate, 2),
                    active: None,
                    next: None,
                    want_play: None,
                    next_token: None,
                    finished: None,
                    last_reported: None,
                    open_output,
                    output: None,
                    output_id: 0,
                    retry_at: Instant::now(),
                    output_error: String::new(),
                    told_no_output: false,
                    bass_level: 0,
                };
                run(&mut w, rx);
            })
            .map_err(|e| e.to_string())?;
        Ok(Engine { tx, shared })
    }

    pub fn play(&self, token: u64, track_id: &str, start_ms: u64) {
        let _ = self.tx.send(Msg::Play { token, track_id: track_id.into(), start_ms });
    }
    pub fn preload(&self, token: u64, track_id: &str) {
        let _ = self.tx.send(Msg::Preload { token, track_id: track_id.into() });
    }
    /// Oublie le titre préparé : le titre en cours se terminera sans enchaîner.
    pub fn cancel_preload(&self) {
        let _ = self.tx.send(Msg::CancelPreload);
    }
    pub fn seek(&self, ms: u64) {
        let _ = self.tx.send(Msg::Seek(ms));
    }
    pub fn stop(&self) {
        let _ = self.tx.send(Msg::Stop);
        self.shared.playing.store(false, Ordering::Relaxed);
    }
    pub fn set_playing(&self, on: bool) {
        if self.shared.playing.swap(on, Ordering::Relaxed) != on {
            let _ = self.tx.send(Msg::Wake);
        }
    }
    pub fn is_playing(&self) -> bool {
        self.shared.playing.load(Ordering::Relaxed)
    }
    pub fn set_volume(&self, v: f32) {
        self.shared.volume.store(v.clamp(0.0, 1.5).to_bits(), Ordering::Relaxed);
    }
    pub fn set_speed(&self, s: f32) {
        let _ = self.tx.send(Msg::Speed(s.clamp(0.5, 2.0)));
    }
    pub fn set_bass(&self, level: usize) {
        let _ = self.tx.send(Msg::Bass(level));
    }
    /// Rouvre la sortie audio, quand le système l'a coupée sans prévenir (appel reçu sur iPhone).
    pub fn reopen_output(&self) {
        let _ = self.tx.send(Msg::ReopenOutput);
    }

    /// Titre entendu et position (ms), latence de sortie déduite.
    pub fn position(&self) -> Option<(u64, i64)> {
        position(&self.shared)
    }
}

fn position(shared: &Shared) -> Option<(u64, i64)> {
    let i = shared.inner.lock().unwrap();
    let rate = shared.rate.load(Ordering::Relaxed) as u64;
    let lat = shared.latency_us.load(Ordering::Relaxed) * rate / 1_000_000;
    let heard = i.played.saturating_sub(lat);
    let p = i.points.iter().rev().find(|p| p.abs <= heard).or_else(|| i.points.front())?;
    let adv = heard.saturating_sub(p.abs) as f64 * 1000.0 / rate as f64 * p.speed as f64;
    Some((p.token, (p.media_ms + adv) as i64))
}

fn run(w: &mut Worker, rx: Receiver<Msg>) {
    loop {
        // Toutes les 8 ms tant que le son avance ; à l'arrêt (en pause, ou rien à jouer), le fil attend un message, avec
        // un réveil de secours espacé, au lieu de se réveiller 125 fois par seconde pour rien.
        w.ensure_output();
        let wait = if w.idle() || w.output.is_none() { IDLE_WAIT } else { Duration::from_millis(8) };
        match rx.recv_timeout(wait) {
            Ok(m) => {
                w.handle(m);
                while let Ok(m) = rx.try_recv() {
                    w.handle(m);
                }
            }
            Err(RecvTimeoutError::Timeout) => {}
            Err(RecvTimeoutError::Disconnected) => return,
        }
        w.pump();
        w.report();
    }
}

/// Consomme le son en temps réel, sans rien jouer.
fn discard(shared: Arc<Shared>, rate: u32) -> (Output, u32) {
    let (keep, closed) = mpsc::channel();
    std::thread::spawn(move || {
        let mut gain = 0.0;
        let mut scratch = vec![0.0f32; (rate as usize / 100) * 2];
        while closed.try_recv() == Err(mpsc::TryRecvError::Empty) {
            // Pas `recv_timeout` : sous Windows, il attend 16 ms au lieu de 10 et le son avancerait trop lentement.
            std::thread::sleep(Duration::from_millis(10));
            fill(&shared, &mut scratch, 2, &mut gain);
        }
    });
    (keep, rate)
}

/// Ouvre la sortie par défaut. Le flux vit dans son propre fil : fermer une sortie en panne peut bloquer.
fn open_device(shared: Arc<Shared>, lost: Lost) -> Result<(Output, u32), String> {
    let (ready, opened) = mpsc::channel();
    let (keep, closed) = mpsc::channel::<()>();
    std::thread::Builder::new()
        .name("unison-output".into())
        .spawn(move || match open_stream(shared, lost) {
            Ok((stream, rate)) => {
                let _ = ready.send(Ok(rate));
                let _ = closed.recv();
                drop(stream);
            }
            Err(e) => {
                let _ = ready.send(Err(e));
            }
        })
        .map_err(|e| e.to_string())?;
    let rate = opened.recv().map_err(|_| "sortie audio arrêtée")??;
    Ok((keep, rate))
}

fn open_stream(shared: Arc<Shared>, lost: Lost) -> Result<(cpal::Stream, u32), String> {
    let host = cpal::default_host();
    let device = host.default_output_device().ok_or("aucune sortie audio")?;
    let supported = device.default_output_config().map_err(|e| e.to_string())?;
    let rate = supported.sample_rate().0;
    let config: cpal::StreamConfig = supported.config();
    let stream = match supported.sample_format() {
        cpal::SampleFormat::F32 => build_stream::<f32>(&device, &config, shared, lost)?,
        cpal::SampleFormat::I16 => build_stream::<i16>(&device, &config, shared, lost)?,
        cpal::SampleFormat::U16 => build_stream::<u16>(&device, &config, shared, lost)?,
        f => return Err(format!("format de sortie non géré : {f:?}")),
    };
    stream.play().map_err(|e| e.to_string())?;
    Ok((stream, rate))
}

#[cfg(test)]
mod tests {
    use super::*;

    /// WAV mono 16 bits silencieux.
    fn wav(secs: u32) -> Vec<u8> {
        let (rate, len) = (8_000u32, 8_000 * secs * 2);
        let mut b = b"RIFF".to_vec();
        b.extend((36 + len).to_le_bytes());
        b.extend(b"WAVEfmt ");
        b.extend(16u32.to_le_bytes());
        b.extend([1, 0, 1, 0]);
        b.extend(rate.to_le_bytes());
        b.extend((rate * 2).to_le_bytes());
        b.extend([2, 0, 16, 0]);
        b.extend(b"data");
        b.extend(len.to_le_bytes());
        b.resize(b.len() + len as usize, 0);
        b
    }

    fn wait(f: impl Fn() -> bool) -> bool {
        (0..500).any(|_| f() || { std::thread::sleep(Duration::from_millis(10)); false })
    }

    /// Pas de sortie au démarrage, puis une qui tombe en panne, remplacée par une d'une autre fréquence.
    #[test]
    fn output_missing_then_lost_is_reopened() {
        let opener: Opener = Arc::new(|_| Ok(Box::new(std::io::Cursor::new(wav(60)))));
        let (tx, rx) = mpsc::channel();
        let (plugged, opens) = (Arc::new(AtomicBool::new(false)), Arc::new(AtomicU32::new(0)));
        let broken: Arc<Mutex<Option<Lost>>> = Default::default();
        let (p2, o2, b2) = (plugged.clone(), opens.clone(), broken.clone());
        let e = Engine::with_output(opener, tx, Box::new(move |shared, lost| {
            if !p2.load(Ordering::Relaxed) {
                return Err("aucune sortie audio".into());
            }
            *b2.lock().unwrap() = Some(lost);
            let n = o2.fetch_add(1, Ordering::Relaxed);
            Ok(discard(shared, if n == 0 { 48_000 } else { 44_100 }))
        })).unwrap();
        let pos = || e.position().map_or(-1, |p| p.1);
        e.play(1, "a", 20_000);
        e.set_playing(true);
        assert!(wait(|| rx.try_iter().any(|e| matches!(e, Event::NoOutput { .. }))), "absence de sortie non signalée");
        assert!(wait(|| pos() >= 0), "titre jamais chargé");
        std::thread::sleep(Duration::from_millis(200));
        assert!((0..20_100).contains(&pos()), "avance sans sortie : {}", pos());
        plugged.store(true, Ordering::Relaxed);
        assert!(wait(|| pos() > 20_500), "ne démarre pas une fois la sortie branchée");

        plugged.store(false, Ordering::Relaxed);
        (broken.lock().unwrap().take().unwrap())("débranchée".into());
        std::thread::sleep(Duration::from_millis(100));
        let stopped = pos();
        std::thread::sleep(Duration::from_millis(200));
        assert_eq!(pos(), stopped, "avance sans sortie");
        plugged.store(true, Ordering::Relaxed);
        assert!(wait(|| pos() > stopped + 300), "ne repart pas");
        assert!(pos() < stopped + 3_000, "position perdue : {stopped} -> {}", pos());
        assert_eq!(opens.load(Ordering::Relaxed), 2);
        assert!(!rx.try_iter().any(|e| matches!(e, Event::Error { .. })));
    }
}
