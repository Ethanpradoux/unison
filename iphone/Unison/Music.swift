import Accessibility
import UIKit
import SwiftUI
import AVFoundation
import MediaPlayer

struct Track: Codable, Identifiable, Hashable {
    let id, title, artist, cover: String
    let durationMs: Int
    var album: String?
    var explicit: Bool?
    var downloadable: Bool {
        !id.hasPrefix("local:") && (!id.hasPrefix("src:") || id.hasPrefix("src:saavn::"))
    }
    var payload: Any { (try? JSONSerialization.jsonObject(with: JSONEncoder().encode(self))) ?? [:] }
}
struct Entry: Decodable {
    let track: Track
    var uid, addedBy: String?
    var rowId, bytes, totalBytes: Int?
    var state: Int?
}
struct Tick: Decodable {
    let position: Int
    var refresh: Bool?
    var message: String?
    var state: Playback?
    enum CodingKeys: String, CodingKey { case position, message, playing, refresh }
    init(from decoder: Decoder) throws {
        let data = try decoder.container(keyedBy: CodingKeys.self)
        position = try data.decode(Int.self, forKey: .position)
        refresh = try data.decodeIfPresent(Bool.self, forKey: .refresh)
        message = try data.decodeIfPresent(String.self, forKey: .message)
        if data.contains(.playing) { state = try Playback(from: decoder) }
    }
}
struct Playback: Decodable {
    var remote: String?
    var item: Entry?
    var playing = false
    var position = 0
    var queue = [Entry]()
    var shuffle = false
    var mode = "OFF"
    var shared = false
    struct Member: Decodable { let id, name: String; var isHost: Bool? }
    var members = [Member]()
    var autoplay = true
    var blind: SharedGame?
}
struct Playlist: Decodable { let pid: Int; let name: String }
struct Library: Decodable {
    var local = [Track]()
    var saved = [ResultItem]()
    var favorites = [Track]()
    var lists = [Playlist]()
    var history = [Entry]()
    var files = [Entry]()
}
struct CollectionPage: Decodable {
    let title: String
    let isAlbum: Bool
    let tracks: [Track]
}
struct Shelf: Decodable { let title: String; let items: [ResultItem] }
struct ResultItem: Decodable {
    let title: String
    var type: String?
    var isAlbum: Bool?
    var browseId, thumbnail, subtitle, id, artist, cover, album: String?
    var durationMs: Int?
    var explicit: Bool?
    var track: Track? {
        guard let id else { return nil }
        return Track(id: id, title: title, artist: artist ?? "", cover: cover ?? "",
                     durationMs: durationMs ?? 0, album: album, explicit: explicit)
    }
}
struct Lyrics: Decodable {
    struct Word: Decodable { let startMs, endMs: Int; let text: String }
    struct Line: Decodable { let timeMs: Int; let text: String; let words: [Word]? }
    let lines: [Line]
}
struct Failure: Decodable, Error { let error: String }

@Observable @MainActor final class Music {
    var playback = Playback()
    var library = Library()
    var sources = [Source]()
    var home = [Shelf]()
    var ready = false
    var expanded = false
    var error: String?
    var invite = ""
    var track: Track? { playback.item?.track }

    func read<T: Decodable>(_ op: String, _ params: [String: Any] = [:], quiet: Bool = false) async -> T? {
        do {
            var input = params
            input["op"] = op
            let data = try JSONSerialization.data(withJSONObject: input)
            let output = await Task.detached {
                let ptr = unison_call(String(decoding: data, as: UTF8.self))
                defer { unison_free(ptr) }
                return Data(String(cString: ptr).utf8)
            }.value
            try Task.checkCancellation()
            if let failure = try? JSONDecoder().decode(Failure.self, from: output) { throw failure }
            if output == Data("null".utf8) { return nil }
            return try JSONDecoder().decode(T.self, from: output)
        } catch is CancellationError {} catch {
            if quiet { return nil }
            self.error = (error as? Failure)?.error ?? error.localizedDescription
        }
        return nil
    }

    func refresh() async {
        if let result: Library = await read("library") { library = result }
    }
    func update(_ op: String, _ params: [String: Any] = [:]) {
        Task {
            let _: Scalar? = await read(op, params)
            await refresh()
        }
    }
    struct Scalar: Decodable {
        init(from decoder: Decoder) throws { _ = try decoder.singleValueContainer() }
    }
    /// Un appel ou Siri a coupé le son : iOS a arrêté la sortie, qu'il faut rouvrir avant de rejouer.
    private var interrupted = false
    private var resumeAfter = false
    private func restoreAudio() {
        resumeAfter = false
        // Refusé (appel encore en cours) : on réessaiera à la prochaine lecture.
        interrupted = (try? AVAudioSession.sharedInstance().setActive(true)) == nil
        if !interrupted { Task { let _: Bool? = await read("reopenAudio") } }
    }
    func command(_ name: String, _ params: [String: Any] = [:]) {
        // La fin d'une interruption n'est pas toujours annoncée : relancer la musique suffit.
        if interrupted && ["resume", "playAll"].contains(name) { restoreAudio() }
        Task { let _: Bool? = await read("cmd", params.merging(["t": name]) { _, new in new }) }
    }
    var undoVersion: Int?
    /// Retire ces titres de la file, ou toute la file ; l'annulation les remet tous.
    func removePending(_ uids: [String]? = nil) {
        Task {
            let version: Int? = await read("removePending", uids.map { ["uids": $0] } ?? [:])
            undoVersion = version
            try? await Task.sleep(for: .seconds(6))
            if undoVersion == version { undoVersion = nil }
        }
    }
    func undoRemoval() {
        guard let version = undoVersion else { return }
        undoVersion = nil
        Task {
            if let restored: Bool = await read("undoRemoval", ["pid": version]), !restored {
                error = "La file a changé, annulation impossible"
            }
        }
    }
    func toggle() { command(playback.playing ? "pause" : "resume") }
    /// Toucher un titre : seul, on le lance avec ses voisins de liste ; à plusieurs, on l'ajoute à la file commune
    /// plutôt que de couper ce que tout le monde écoute.
    func play(_ tracks: [Track], _ index: Int) {
        guard tracks.indices.contains(index) else { return }
        if playback.shared && playback.item != nil {
            let track = tracks[index].payload
            Task {
                // Faux si la commande n'est pas partie (session en cours de reconnexion).
                let sent: Bool? = await read("cmd", ["t": "add", "track": track])
                if sent == true { show("Ajouté à la file") }
            }
        } else {
            playAll(tracks, index)
        }
    }
    /// Mix, radio : remplace la file, même à plusieurs (c'est une action explicite).
    func playAll(_ tracks: [Track], _ index: Int = 0) {
        command("playAll", ["tracks": tracks.map(\.payload), "index": index])
    }
    /// Message court, qui s'efface tout seul.
    private(set) var notice: String?
    private var noticeId = 0
    private func show(_ text: String) {
        notice = text
        AccessibilityNotification.Announcement(text).post()
        noticeId += 1
        let id = noticeId
        Task {
            try? await Task.sleep(for: .seconds(2.5))
            if noticeId == id { notice = nil }
        }
    }
    var mix: [Track] {
        var seen = Set<String>()
        let offline = library.files.filter { $0.state == 3 }.map(\.track)
        let candidates = library.favorites + library.local + offline + library.history.map(\.track)
        return candidates.filter { seen.insert($0.id).inserted }
    }
    func download(_ songs: [Track]) {
        Task {
            var known = Set(library.files.filter { $0.state != 4 }.map { $0.track.id })
            for song in songs where song.downloadable && known.insert(song.id).inserted {
                let _: Bool? = await read("download", ["track": song.payload])
            }
            await refresh()
        }
    }
    func append(_ songs: [Track], to pid: Int) async -> Int? {
        let added: Int? = await read("appendMany", ["tracks": songs.map(\.payload), "pid": pid])
        await refresh()
        return added
    }
    func configureAudio() {
        let defaults = UserDefaults.standard
        update("bass", ["pid": defaults.integer(forKey: "bass")])
        update("source", ["pid": defaults.integer(forKey: "source"),"lite": defaults.bool(forKey:"lite")])
    }
    var loading = true
    func loadHome() async {
        loading = true
        defer { loading = false }
        home = await read("home", quiet: true) ?? home
        if let seed = library.history.first(where: { !$0.track.id.contains(":") })?.track {
            let related: [Shelf] = await read("related", ["arg":seed.id], quiet:true) ?? []
            if let shelf = related.first(where: { !$0.items.isEmpty }) {
                home.insert(Shelf(title: "Pour toi · " + seed.title, items: shelf.items), at: 0)
            }
        }
    }
    func start() async {
        let session = AVAudioSession.sharedInstance()
        do {
            try session.setCategory(.playback)
            try session.setActive(true)
        } catch { self.error = error.localizedDescription }
        let defaults = UserDefaults.standard
        let id = defaults.string(forKey: "device") ?? UUID().uuidString
        defaults.set(id, forKey: "device")
        guard let _: Bool = await read("init", ["arg": URL.applicationSupportDirectory.path, "id": id]) else { return }
        sources = await read("sources") ?? []
        let _: Bool? = await read("auto", ["pid": defaults.bool(forKey:"autoSync") ? 1 : 0])
        setupControls()
        configureAudio()
        update("scan")
        ready = true
        if UserDefaults.standard.bool(forKey: "autoResume") {
            Task {
                for _ in 0..<15 {
                    guard UIApplication.shared.applicationState == .active,
                          UserDefaults.standard.bool(forKey: "autoResume") else { return }
                    let done: Bool? = await read("autoResume", quiet: true)
                    if done != false { return }
                    try await Task.sleep(for: .seconds(1))
                }
            }
        }
        await refresh()
        #if targetEnvironment(simulator)
        if ProcessInfo.processInfo.arguments.contains("-layout-test") {
            let song = Track(id: "fixture", title: "Test de mise en page • Un titre très long", artist: "Unison", cover: "", durationMs: 180000)
            playback.item = Entry(track: song)
            playback.position = 42000
            library.history = [Entry(track: song)]
            home = [Shelf(title: "Test de mise en page", items: [ResultItem(title: song.title, id: song.id, artist: song.artist)])]
            if ProcessInfo.processInfo.arguments.contains("-blend") {
                playback.shared = true
                playback.members = [.init(id:"1",name:"Lou"),.init(id:"2",name:"Camille")]
                let shared = Track(id:"one", title:"Lumière", artist:"Solstice", cover:"", durationMs:170000)
                let other = Track(id:"two", title:"La traversée", artist:"Rivage", cover:"", durationMs:192000)
                playback.item = Entry(track:shared, addedBy:"1")
                playback.queue = [Entry(track:other,addedBy:"2"),Entry(track:shared,addedBy:"2")]
                precondition(Blend(playback)?.percent == 50 && Blend(playback)?.songs.map(\.id) == ["one","two"])
            }
            loading = false
            expanded = ProcessInfo.processInfo.arguments.contains("-player")
            return
        }
        #endif
        Task { await loadHome() }
        var failed = false
        while !Task.isCancelled {
            // Après un échec, l'état complet : celui qu'on n'a pas su lire ne serait pas renvoyé.
            guard let tick: Tick = await read(failed ? "state" : "tick", quiet: true) else {
                failed = true
                try? await Task.sleep(for: .seconds(1))
                continue
            }
            failed = false
            if tick.refresh == true { await refresh() }
            if let message = tick.message { error = message }
            if let next = tick.state {
                let changed = next.item?.uid != playback.item?.uid
                if changed || next.playing != playback.playing || abs(next.position - playback.position) > 1500 {
                    publish(next)
                }
                playback = next
                if changed { await refresh() }
            } else { playback.position = tick.position }
            if library.files.contains(where: { ($0.state ?? 3) < 2 }) { await refresh() }
            try? await Task.sleep(for: .milliseconds(playback.playing ? 250 : 700))
        }
    }
    private func publish(_ next: Playback) {
        let info = MPNowPlayingInfoCenter.default()
        guard let song = next.item?.track else { info.nowPlayingInfo = nil; return }
        info.nowPlayingInfo = [MPMediaItemPropertyTitle: song.title, MPMediaItemPropertyArtist: song.artist,
            MPMediaItemPropertyPlaybackDuration: Double(song.durationMs)/1000,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: Double(next.position)/1000,
            MPNowPlayingInfoPropertyPlaybackRate: next.playing ? 1.0 : 0.0]
    }
    private func setupControls() {
        let center = MPRemoteCommandCenter.shared()
        for (button, action) in [(center.playCommand,"resume"),(center.pauseCommand,"pause"),
                                 (center.nextTrackCommand,"skip"),(center.previousTrackCommand,"previous")] {
            button.addTarget { [weak self] _ in
                Task { @MainActor in self?.command(action) }
                return .success
            }
        }
        NotificationCenter.default.addObserver(forName: AVAudioSession.interruptionNotification, object: nil, queue: .main) { [weak self] event in
            let type = event.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt
            let options = AVAudioSession.InterruptionOptions(rawValue: event.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0)
            Task { @MainActor in
                guard let self else { return }
                if type == AVAudioSession.InterruptionType.began.rawValue {
                    // Un second appel pendant le premier : la musique est déjà en pause, on garde ce qui jouait avant.
                    if !self.interrupted { self.resumeAfter = self.playback.playing }
                    self.interrupted = true
                    self.command("pause")
                } else if type == AVAudioSession.InterruptionType.ended.rawValue {
                    let resume = self.resumeAfter && options.contains(.shouldResume)
                    self.restoreAudio()
                    if resume { self.command("resume") }
                }
            }
        }
        NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] event in
            if event.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue {
                Task { @MainActor in self?.command("pause") }
            }
        }
    }
}
