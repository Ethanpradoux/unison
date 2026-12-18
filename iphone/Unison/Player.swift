import SwiftUI

struct Mini: View {
    @Environment(Music.self) var music
    let song: Track
    var body: some View {
        HStack(spacing: 0) {
            Button { music.expanded = true } label: {
                HStack {
                    Cover(url: song.cover).frame(width: 34)
                    Text(song.title).font(.subheadline.bold()).lineLimit(1)
                    Spacer(minLength: 0)
                }.contentShape(Rectangle())
            }
            Button { music.toggle() } label: {
                Image(systemName: music.playback.playing ? "pause.fill" : "play.fill").frame(width: 44,height: 44)
            }.accessibilityLabel(music.playback.playing ? "Pause" : "Lecture")
            Button { music.command("skip") } label: {
                Image(systemName: "forward.fill").frame(width: 44,height: 44)
            }.accessibilityLabel("Suivant")
        }.buttonStyle(.plain).padding(.horizontal,12)
        .simultaneousGesture(DragGesture().onEnded { if $0.translation.height < -30 { music.expanded = true } })
    }
}

struct Player: View {
    @Environment(Music.self) var music
    @State private var page = 0
    @State private var seek: Double?
    @State private var minutes = 30
    var body: some View {
        if let song = music.track {
            VStack(spacing: 16) {
                Picker("Vue", selection: $page) {
                    Text("Lecture").tag(0)
                    Text("Paroles").tag(1)
                    Text("File").tag(2)
                }.pickerStyle(.segmented)
                Group {
                    if page == 1 { Karaoke(song: song) }
                    else if page == 2 { QueueView() }
                    else {
                        Cover(url: song.cover).shadow(radius: 18,y: 10)
                            .gesture(DragGesture().onEnded { drag in
                                let x = drag.translation.width
                                if abs(x) > 60 { music.command(x < 0 ? "skip" : "previous") }
                            })
                    }
                }.frame(maxHeight: .infinity)
                HStack {
                    VStack(alignment: .leading) {
                        Text(song.title).font(.title2.bold())
                        Text(song.artist).foregroundStyle(.secondary)
                    }.lineLimit(1)
                    Spacer()
                    Button { music.update("favorite", ["track": song.payload]) } label: {
                        Image(systemName: music.library.favorites.contains(where: { $0.id == song.id }) ? "heart.fill" : "heart")
                    }.accessibilityLabel("Favoris")
                    Menu { TrackMenu(song: song) } label: { Image(systemName: "ellipsis") }
                }.buttonStyle(.glass)
                Slider(value: Binding(get: { seek ?? Double(min(music.playback.position,song.durationMs)) },
                                      set: { seek = $0 }), in: 0...Double(max(song.durationMs,1))) { editing in
                    if !editing, let value = seek {
                        music.command("seek", ["positionMs": Int(value)])
                        seek = nil
                    }
                }.accessibilityLabel("Position")
                controls
                if !music.playback.shared {
                    Menu("Minuteur", systemImage: "moon.zzz") {
                        ForEach([5,15,30,60], id: \.self) { m in
                            Button("\(m) min") { music.update("timer", ["pid": m]) }
                        }
                        Stepper("\(minutes) min", value: $minutes, in: 1...720)
                        Button("Arrêter dans \(minutes) min") { music.update("timer", ["pid": minutes]) }
                        Button("Fin du titre") { music.update("timer", ["pid": -1]) }
                        Button("Annuler") { music.update("timer", ["pid": 0]) }
                    }
                }
            }
            .padding(24)
            .background {
                AsyncImage(url: URL(string: song.cover)) { image in
                    image.resizable().scaledToFill().blur(radius: 80).opacity(0.35)
                } placeholder: { Color.indigo.opacity(0.15) }
                .ignoresSafeArea()
            }
        }
    }
    var controls: some View {
        let p = music.playback
        return HStack {
            Button("Aléatoire", systemImage: "shuffle") { music.command("shuffle", ["on": !p.shuffle]) }.opacity(p.shuffle ? 1 : 0.5)
            Spacer()
            Button("Précédent", systemImage: "backward.fill") { music.command("previous") }
            Spacer()
            Button(p.playing ? "Pause" : "Lecture", systemImage: p.playing ? "pause.fill" : "play.fill") { music.toggle() }
                .font(.largeTitle).buttonStyle(.glassProminent).buttonBorderShape(.circle)
            Spacer()
            Button("Suivant", systemImage: "forward.fill") { music.command("skip") }
            Spacer()
            Button("Répéter", systemImage: p.mode == "ONE" ? "repeat.1" : "repeat") {
                music.command("repeat", ["mode": p.mode == "OFF" ? "ALL" : p.mode == "ALL" ? "ONE" : "OFF"])
            }.opacity(p.mode == "OFF" ? 0.5 : 1)
        }.labelStyle(.iconOnly).font(.title3).buttonStyle(.plain)
    }
}
struct QueueView: View {
    @Environment(Music.self) var music
    var body: some View {
        let rows = music.playback.queue

        List {
            Button("Vider la file", role: .destructive) { music.command("clear") }
            ForEach(rows, id: \.uid) { row in
                Button(row.track.title) { music.command("playNow", ["uid": row.uid ?? ""]) }
            }.onDelete { offsets in
                for i in offsets { music.command("remove", ["uid": rows[i].uid ?? ""]) }
            }.onMove { from, to in
                guard let i = from.first, rows.indices.contains(i) else { return }
                music.command("move", ["uid": rows[i].uid ?? "", "toIndex": to > i ? to-1 : to])
            }
        }.listStyle(.plain).scrollContentBackground(.hidden)
    }
}
struct Karaoke: View {
    @Environment(Music.self) var music
    let song: Track
    @State private var lines = [Lyrics.Line]()
    var body: some View {
        let now = music.playback.position
        let current = lines.lastIndex { $0.timeMs <= now } ?? 0
        ScrollViewReader { reader in
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 18) {
                    ForEach(lines.indices, id: \.self) { i in
                        let line = lines[i]
                        Button { music.command("seek", ["positionMs": line.timeMs]) } label: {
                            highlighted(line, now).font(.title2.bold()).multilineTextAlignment(.leading)
                        }.id(i).opacity(i == current ? 1 : 0.48)
                    }
                }
            }.onChange(of: current) { _, i in withAnimation { reader.scrollTo(i, anchor: .center) } }
        }
        .task(id: song.id) {
            lines = []
            let result: Lyrics? = await music.read("lyrics", ["track": song.payload])
            if !Task.isCancelled { lines = result?.lines ?? [] }
        }
    }
    func highlighted(_ line: Lyrics.Line, _ now: Int) -> Text {
        guard let words = line.words, !words.isEmpty else { return Text(line.text) }
        var text = AttributedString()
        for word in words {
            var part = AttributedString(word.text)
            part.foregroundColor = (word.startMs..<max(word.startMs,word.endMs)).contains(now) ? Color.accentColor : Color.primary
            text += part
        }
        return Text(text)
    }
}
