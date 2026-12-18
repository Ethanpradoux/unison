import SwiftUI
import AVFoundation
import MediaPlayer

struct Track: Codable, Identifiable, Hashable {
    let id, title, artist, cover: String
    let durationMs: Int
    var album: String?
    var explicit: Bool?
    var payload: Any { (try? JSONSerialization.jsonObject(with: JSONEncoder().encode(self))) ?? [:] }
}
struct Entry: Decodable {
    let track: Track
    var uid: String?
    var state: Int?
}
struct Playback: Decodable {
    var item: Entry?
    var playing = false
    var position = 0
    var queue = [Entry]()
    var shuffle = false
    var mode = "OFF"
    var shared = false
    enum CodingKeys: String, CodingKey { case item, playing, position, queue, shuffle, mode, shared }
}
struct Playlist: Decodable { let pid: Int; let name: String }
struct Library: Decodable {
    var saved = [ResultItem]()
    var favorites = [Track]()
    var lists = [Playlist]()
    var history = [Entry]()
    var files = [Entry]()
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
    var home = [Shelf]()
    var ready = false
    var expanded = false
    var error: String?
    var invite = ""
    var track: Track? { playback.item?.track }

    func read<T: Decodable>(_ op: String, _ params: [String: Any] = [:]) async -> T? {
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
    func command(_ name: String, _ params: [String: Any] = [:]) {
        Task { let _: Bool? = await read("cmd", params.merging(["t": name]) { _, new in new }) }
    }
    func toggle() { command(playback.playing ? "pause" : "resume") }
    func play(_ tracks: [Track], _ index: Int) {
        command("playAll", ["tracks": tracks.map(\.payload), "index": index])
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
        setupControls()
        ready = true
        await refresh()
        Task { home = await read("home") ?? [] }
        while !Task.isCancelled {
            if let next: Playback = await read("state") {
                let changed = next.item?.uid != playback.item?.uid
                if changed || next.playing != playback.playing || abs(next.position - playback.position) > 1500 {
                    publish(next)
                }
                playback = next
                if changed || library.files.contains(where: { ($0.state ?? 3) < 2 }) { await refresh() }
            }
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
            if event.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt == AVAudioSession.InterruptionType.began.rawValue {
                Task { @MainActor in self?.command("pause") }
            }
        }
        NotificationCenter.default.addObserver(forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main) { [weak self] event in
            if event.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt == AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue {
                Task { @MainActor in self?.command("pause") }
            }
        }
    }
}
