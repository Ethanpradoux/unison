import SwiftUI

struct TeamScores: View {
    let scores: [SharedGame.Score]
    var body: some View {
        Section("Équipes · moyenne des points") {
            ForEach(0..<2, id: \.self) { side in
                let members = scores.indices.filter { $0 % 2 == side }.map { scores[$0] }
                let mean = Double(members.reduce(0) { $0 + $1.points }) / Double(max(1, members.count))
                VStack(alignment: .leading) {
                    LabeledContent(side == 0 ? "Équipe A" : "Équipe B", value: mean.formatted(.number.precision(.fractionLength(0...1))))
                    Text(members.map(\.name).joined(separator: " · ")).font(.caption)
                }
            }
        }
    }
}

struct Blend {
    let songs: [Track]
    let artists: [String]
    let common: [String]
    let percent: Int?
    init?(_ playback: Playback) {
        guard playback.shared, playback.blind == nil else { return nil }
        let members = Set(playback.members.map(\.id))
        var order = [String]()
        var lists = [String:[Track]]()
        var ids = [String:Set<String>]()
        var artistsByName = [String:String]()
        var artistFans = [String:Set<String>]()
        var shared = [String:String]()
        var seen = Set<String>()
        for entry in [playback.item].compactMap({ $0 }) + playback.queue {
            let t = entry.track
            guard let owner = entry.addedBy, owner != "auto", members.contains(owner),
                  !t.id.hasPrefix("local:"), ids[owner, default: []].insert(t.id).inserted else { continue }
            if lists[owner] == nil { order.append(owner) }
            lists[owner, default: []].append(t)
            if !seen.insert(t.id).inserted { shared[t.id] = t.title }
            let name = t.artist.trimmingCharacters(in: .whitespacesAndNewlines)
            if !name.isEmpty {
                artistsByName[name.lowercased()] = name
                artistFans[name.lowercased(), default: []].insert(owner)
            }
        }
        guard order.count >= 2 else { return nil }
        let slots = min(10, lists.values.map(\.count).min() ?? 0)
        seen.removeAll()
        var mix = [Track]()
        for index in 0..<slots {
            for id in order {
                if let song = lists[id]?[index], seen.insert(song.id).inserted { mix.append(song) }
            }
        }
        songs = mix
        common = shared.values.sorted()
        artists = artistFans.filter { $0.value.count > 1 }.compactMap { artistsByName[$0.key] }.sorted()
        percent = artistFans.isEmpty ? nil : 100 * artists.count / artistFans.count
    }
}

struct BlendView: View {
    @Environment(Music.self) var music
    @State private var saved = false
    var body: some View {
        List {
            if let blend = Blend(music.playback) {
                if let percent = blend.percent {
                    Text("\(percent) % d’artistes en commun").font(.title2.bold())
                }
                if !blend.artists.isEmpty { Text(blend.artists.joined(separator: " · ")) }
                if !blend.common.isEmpty { Section("Titres communs") { Text(blend.common.joined(separator: " · ")) } }
                Section("Votre mix") {
                    Button(saved ? "Playlist enregistrée" : "Enregistrer dans ma bibliothèque") {
                        Task {
                            if let _: Int = await music.read("blend", ["songs":blend.songs.map(\.payload)]) {
                                saved = true
                                await music.refresh()
                            }
                        }
                    }.disabled(saved)
                    Tracks(items: blend.songs)
                }
            } else {
                Text("Ajoutez des titres à la file depuis au moins deux appareils. Les fichiers locaux et la radio automatique sont exclus.")
            }
        }.navigationTitle("Unison Blend")
    }
}

struct Devices: View {
    @AppStorage("autoResume") private var autoResume = false
    struct Device: Decodable, Identifiable {
        let id, name: String
        let track: Track?
        let pickable: Bool
    }
    struct Status: Decodable { let target: String?; let devices: [Device] }
    @Environment(Music.self) var music
    @State private var status = Status(target: nil, devices: [])
    @State private var email = ""
    func choose(_ id: String) {
        Task {
            let _: Bool? = await music.read("choose", ["arg":id])
            status = await music.read("devices") ?? status
        }
    }
    var body: some View {
        Form {
            if email.isEmpty {
                NavigationLink("Se connecter à Unison") { AccountView() }
            } else if music.playback.shared || music.playback.blind != nil || !music.invite.isEmpty {
                Text("Quitte la session ou la partie pour changer d’appareil.")
            } else {
                Toggle("Reprendre sur cet iPhone au démarrage", isOn: $autoResume)
                Section("Choisir où lire la musique") {
                    Button { choose("") } label: {
                        Label("Cet iPhone", systemImage: status.target == nil ? "checkmark.circle.fill" : "iphone")
                    }
                    ForEach(status.devices) { device in
                        Button { choose(device.id) } label: {
                            Label(device.name, systemImage: device.id == status.target ? "checkmark.circle.fill" : "hifispeaker")
                            if let song = device.track { Text(song.title).font(.caption) }
                        }.disabled(!device.pickable)
                    }
                    if status.devices.isEmpty { Text("Ouvre Unison sur un autre appareil avec le même compte.") }
                }
                if status.target != nil {
                    Text("Le lecteur et la file pilotent désormais l’appareil sélectionné.")
                    Button("Afficher le lecteur") { music.expanded = true }.disabled(music.track == nil)
                }
            }
        }.navigationTitle("Appareils").task {
            email = await music.read("email") ?? ""
            while !Task.isCancelled {
                if let next: Status = await music.read("devices") { status = next }
                try? await Task.sleep(for: .seconds(2))
            }
        }
    }
}
