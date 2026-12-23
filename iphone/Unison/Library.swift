import SwiftUI
import UniformTypeIdentifiers

struct CollectionView: View {
    @Environment(Music.self) var music
    @State private var query = ""
    @State private var hits = [Track]()
    var body: some View {
        List {
            if !query.isEmpty { Tracks(items: hits) }
            else {
                NavigationLink("Favoris") { SongList(title: "Favoris", songs: music.library.favorites) }
                NavigationLink("Historique") { History() }
                NavigationLink("Téléchargements") { Downloads() }
                NavigationLink("Mes fichiers et import CSV") { ImportView() }
                NavigationLink("Ensemble") { Together() }
                NavigationLink("Blind Test") { BlindSetup(songs: music.mix) }
                NavigationLink("Wrapped") { Wrapped() }
                Section("Albums et artistes") { Results(items: music.library.saved) }
                PlaylistSection(showHeader: true)
            }
        }.navigationTitle("Bibliothèque").refreshable { await music.refresh() }
            .searchable(text: $query)
            .task(id: query) {
                guard !query.isEmpty else { hits = []; return }
                if let result: [Track] = await music.read("searchLocal", ["arg": query]) {
                    let local = music.library.local.filter { $0.matches(query) && !result.contains($0) }
                    hits = result + local
                }
            }
    }
}

struct PlaylistSection: View {
    @Environment(Music.self) var music
    @State private var name = ""
    @State private var deleting: Playlist?
    var showHeader = false

    var body: some View {
        Section {
            HStack {
                TextField("Nouvelle playlist", text: $name)
                Button("Créer") {
                    music.update("create", ["arg": name])
                    name = ""
                }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
            }
            ForEach(music.library.lists, id: \.pid) { list in
                NavigationLink(list.name) { PlaylistView(list: list) }
                    .swipeActions { Button("Supprimer", role: .destructive) { deleting = list } }
            }
        } header: {
            if showHeader { Text("Playlists") }
        }
        .confirmationDialog("Supprimer cette playlist ?", isPresented: Binding(get: { deleting != nil }, set: { if !$0 { deleting = nil } }), presenting: deleting) { list in
            Button("Supprimer « \(list.name) »", role: .destructive) { music.update("dropList", ["pid": list.pid]) }
        }
    }
}

extension Track {
    func matches(_ text: String) -> Bool {
        text.isEmpty || title.localizedCaseInsensitiveContains(text) || artist.localizedCaseInsensitiveContains(text)
    }
}

struct History: View {
    @Environment(Music.self) var music
    @State private var confirm = false
    var body: some View {
        SongList(title: "Historique", songs: music.library.history.map(\.track))
            .toolbar { Button("Effacer") { confirm = true } }
            .confirmationDialog("Effacer l’historique et les données Wrapped locales ?", isPresented: $confirm) {
                Button("Effacer", role: .destructive) { music.update("clearHistory") }
            }
    }
}

struct SongList: View {
    @Environment(Music.self) var music
    let title: String
    let songs: [Track]
    @State private var query = ""
    @State private var selection = Set<Int>()
    @State private var selecting = false
    var selected: [Track] { songs.indices.filter { selection.contains($0) }.map { songs[$0] } }
    var body: some View {
        List {
            if selecting {
                Menu("Actions (\(selected.count))") {
                    Button("Ajouter à la file") { music.command("addMany", ["tracks": selected.map(\.payload)]) }
                    Button("Lire ensuite") { music.command("addMany", ["tracks": selected.map(\.payload), "playNext": true]) }
                    Button("Télécharger") { music.download(selected) }
                    ForEach(music.library.lists, id: \.pid) { list in
                        Button("Ajouter à \(list.name)") {
                            let songs = selected
                            Task { _ = await music.append(songs, to: list.pid) }
                        }
                    }
                }.disabled(selection.isEmpty)
                ForEach(songs.indices, id: \.self) { i in
                    if songs[i].matches(query) {
                        Button {
                            if !selection.insert(i).inserted { selection.remove(i) }
                        } label: { Label(songs[i].title, systemImage: selection.contains(i) ? "checkmark.circle.fill" : "circle") }
                    }
                }
            } else {
                NavigationLink("Blind Test") { BlindSetup(songs: songs) }
                Button("Télécharger la liste") { music.download(songs) }
                Tracks(items: songs, query: query)
            }
        }.navigationTitle(title).searchable(text: $query)
            .toolbar { Button(selecting ? "Terminer" : "Sélectionner") { selection.removeAll(); selecting.toggle() } }
    }
}

struct PlaylistView: View {
    @Environment(Music.self) var music
    let list: Playlist
    @State private var rows = [Entry]()
    @State private var name = ""
    @State private var editing = false
    func reload() async { rows = await music.read("playlist", ["pid": list.pid]) ?? [] }
    func change(_ op: String, _ id: Int?, to: Int = 0) {
        guard let id else { return }
        Task {
            let _: Bool? = await music.read(op, ["pid": id, "to": to])
            await reload()
            await music.refresh()
        }
    }
    var body: some View {
        List {
            NavigationLink("Rechercher et sélectionner") { SongList(title: list.name, songs: rows.map(\.track)) }
            ForEach(rows, id: \.rowId) { row in
                Button {
                    if let i = rows.firstIndex(where: { $0.rowId == row.rowId }) { music.play(rows.map(\.track), i) }
                } label: {
                    HStack { Cover(url: row.track.cover).frame(width: 44); Text(row.track.title) }
                }.buttonStyle(.plain).contextMenu { TrackMenu(song: row.track) }
            }.onDelete { offsets in
                for i in offsets { change("removeRow", rows[i].rowId) }
            }.onMove { offsets, to in
                guard let i = offsets.first else { return }
                change("moveRow", rows[i].rowId, to: to > i ? to - 1 : to)
            }
        }.navigationTitle(list.name).task { await reload() }
            .toolbar {
                EditButton()
                Button("Renommer") { name = list.name; editing = true }
            }.alert("Renommer", isPresented: $editing) {
                TextField("Nom", text: $name)
                Button("Enregistrer") { music.update("rename", ["pid": list.pid, "arg": name]) }.disabled(name.isEmpty)
                Button("Annuler", role: .cancel) {}
            }
    }
}

struct ImportView: View {
    @Environment(Music.self) var music
    @State private var csv = false
    @State private var importing = false
    @State private var destination = 0
    @State private var busy = false
    @State private var report: Report?
    struct Report: Decodable { let count: Int; let missing, failed: [String] }
    var body: some View {
        List {
            Section("Fichiers audio") {
                Button("Copier depuis Fichiers") { csv = false; importing = true }
                Tracks(items: music.library.local)
            }
            Section("Importer un CSV via YouTube Music") {
                Picker("Destination", selection: $destination) {
                    Text("Favoris").tag(0)
                    ForEach(music.library.lists, id: \.pid) { Text($0.name).tag($0.pid) }
                }
                Button("Choisir un fichier CSV") { csv = true; importing = true }
                if busy { ProgressView() }
                if let report {
                    Text("\(report.count) titres trouvés")
                    if !report.failed.isEmpty { Text("Connexion coupée : \(report.failed.count) titres à réessayer") }
                    ForEach(report.failed.indices, id: \.self) { Text("Non cherché · " + report.failed[$0]) }
                    ForEach(report.missing.indices, id: \.self) { Text("Introuvable · " + report.missing[$0]) }
                }
            }
        }.disabled(busy).navigationTitle("Mes fichiers")
            .fileImporter(isPresented: $importing, allowedContentTypes: csv ? [.commaSeparatedText, .plainText] : [.audio], allowsMultipleSelection: !csv) { result in
                Task {
                    busy = true
                    defer { busy = false }
                    do {
                        let urls = try result.get()
                        for url in urls {
                            let scoped = url.startAccessingSecurityScopedResource()
                            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
                            if csv {
                                let text = try String(contentsOf: url, encoding: .utf8)
                                report = await music.read("csv", ["arg": text, "pid": destination])
                            } else {
                                guard ["mp3","m4a","flac","ogg","wav"].contains(url.pathExtension.lowercased()) else { throw CocoaError(.fileReadUnsupportedScheme) }
                                let target = URL.applicationSupportDirectory.appending(path: "Music").appendingPathComponent(url.lastPathComponent)
                                try await Task.detached { try FileManager.default.copyItem(at: url, to: target) }.value
                            }
                        }
                    } catch { music.error = error.localizedDescription }
                    music.update("scan")
                }
            }
    }
}

struct Downloads: View {
    @Environment(Music.self) var music
    var body: some View {
        List {
            let size = music.library.files.reduce(0) { $0 + ($1.bytes ?? 0) }
            Text(ByteCountFormatter.string(fromByteCount: Int64(size), countStyle: .file))
            ForEach(music.library.files.filter { $0.state != 3 }, id: \.track.id) { file in
                HStack {
                    Text(file.track.title)
                    Spacer()
                    if file.state == 4 || file.state == 2 {
                        Button("Relancer") { music.update("download", ["track":file.track.payload]) }
                    } else {
                        if let total = file.totalBytes, total > 0 {
                            ProgressView(value: Double(file.bytes ?? 0), total: Double(total))
                        } else { ProgressView() }
                        Button("Suspendre") { music.update("pauseFile", ["track":file.track.payload]) }
                    }
                }.swipeActions {
                    Button("Supprimer", role: .destructive) { music.update("delete", ["track":file.track.payload]) }
                }
            }
            Tracks(items: music.library.files.filter { $0.state == 3 }.map(\.track))
        }.navigationTitle("Téléchargements")
    }
}
