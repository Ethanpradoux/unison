import SwiftUI

@main struct UnisonApp: App {
    var body: some Scene {
        WindowGroup { UnisonWindow() }
    }
}

struct UnisonWindow: View {
    @AppStorage("appearance") var appearance = 0
    @State private var music = Music()
    @State private var pendingQuiz = ""
    @State private var quiz: WrappedCard?
    @State private var invitation = ""
    private func openLink(_ url: URL) {
        guard url.scheme == "unison" else { return }
        if url.host == "join" { invitation = url.absoluteString }
        if url.host == "wrapped" {
            pendingQuiz = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems?.first(where: { $0.name == "d" })?.value ?? ""
        }
    }
    var body: some View {
        ZStack {
            if music.ready {
                #if targetEnvironment(simulator)
                if ProcessInfo.processInfo.arguments.contains("-stories") {
                    Stories(card: WrappedCard(n:"Lou",p:"2026-11",m:1820,c:603,r:42,a:["Solstice"],t:["Lumière"],u:["Solstice"],h:20,d:3,s:10,e:"Balanced"))
                } else if ProcessInfo.processInfo.arguments.contains("-blend") {
                    NavigationStack { BlendView() }
                } else if ProcessInfo.processInfo.arguments.contains("-teams") {
                    NavigationStack {
                        List { TeamScores(scores:[.init(name: "Lou", memberId: "demo-Lou", points: 600, history: []),.init(name: "Camille", memberId: "demo-Camille", points: 800, history: []),.init(name: "Alex", memberId: "demo-Alex", points: 400, history: [])]) }.navigationTitle("Blind Test")
                    }
                } else if ProcessInfo.processInfo.arguments.contains("-album") {
                    NavigationStack { Detail(id: "fixture", artist: false).navigationTitle("Solstice") }
                } else { Root() }
                #else
                Root()
                #endif
            } else { ProgressView("Unison") }
        }
        // Avant `environment` : placé après, le message n'aurait pas accès à `music` et l'app planterait.
        .overlay(alignment: .top) { Notice() }
        .environment(music)
        .preferredColorScheme(appearance == 0 ? nil : (appearance == 1 ? .light : .dark))
        .tint(.indigo)
        .task { await music.start() }
        .onOpenURL(perform: openLink)
        #if targetEnvironment(simulator)
        .onAppear {
            let args = ProcessInfo.processInfo.arguments
            if let i = args.firstIndex(of: "-quiz-link"), i+1 < args.count, let url = URL(string: args[i+1]) { openLink(url) }
        }
        #endif
        .task(id: music.ready ? pendingQuiz : "") {
            guard music.ready, !pendingQuiz.isEmpty else { return }
            let card: WrappedCard? = await music.read("quiz", ["arg": pendingQuiz], quiet: true)
            guard !Task.isCancelled else { return }
            pendingQuiz = ""
            if let card, card.valid { music.expanded = false; quiz = card }
            else { music.error = "Lien Wrapped invalide ou incompatible." }
        }
        .overlay {
            if let card = quiz {
                WrappedQuiz(card: card, close: { quiz = nil })
                    .background(.background)
                    .accessibilityAddTraits(.isModal)
            }
        }
        .confirmationDialog("Rejoindre cette session Unison ?", isPresented: Binding(get: { music.ready && !invitation.isEmpty }, set: { if !$0 { invitation = "" } }), presenting: invitation) { link in
            Button("Rejoindre") { music.update("join", ["arg": link]) }
        }
        .alert("Unison", isPresented: Binding(get: { music.error != nil }, set: { _ in music.error = nil })) {
            Button("OK") { music.error = nil }
        } message: { Text(music.error ?? "") }
    }
}

/// Message court en haut de l'écran, qui s'efface tout seul et ne bloque rien (voir `Music.show`).
private struct Notice: View {
    @Environment(Music.self) var music
    var body: some View {
        if let notice = music.notice {
            Text(notice).font(.subheadline.bold()).padding(.horizontal, 16).padding(.vertical, 10)
                .background(.regularMaterial, in: .capsule).padding(.top, 8).allowsHitTesting(false)
        }
    }
}

struct Root: View {
    @Environment(Music.self) var music
    var body: some View {
        @Bindable var model = music
        TabView {
            Tab("Accueil", systemImage: "house.fill") {
                NavigationStack {
                    Home()
                    .navigationTitle("Unison")
                    .refreshable { await music.loadHome() }
                    .toolbar {
                        NavigationLink { Devices() } label: { Label("Appareils", systemImage: music.playback.remote == nil ? "hifispeaker.2" : "hifispeaker.2.fill") }
                        NavigationLink { Settings() } label: { Label("Réglages", systemImage: "gearshape") }
                    }
                }
            }
            Tab("Bibliothèque", systemImage: "books.vertical.fill") { NavigationStack { CollectionView() } }
            Tab("Favoris", systemImage: "heart.fill") {
                NavigationStack { SongList(title: "Favoris", songs: music.library.favorites) }
            }
            Tab("Playlists", systemImage: "music.note.list") {
                NavigationStack {
                    List { PlaylistSection() }
                        .navigationTitle("Playlists")
                        .refreshable { await music.refresh() }
                }
            }
            Tab(role: .search) { NavigationStack { Search() } }
        }
        .modifier(PlayerAccessory(song: music.track))
        .sheet(isPresented: $model.expanded) {
            // Une feuille recouvre l'app : le message y est répété.
            Player().overlay(alignment: .top) { Notice() }.presentationDragIndicator(.visible)
        }
    }
}

private struct PlayerAccessory: ViewModifier {
    let song: Track?

    @ViewBuilder func body(content: Content) -> some View {
        if #available(iOS 26.1, *) {
            content.tabViewBottomAccessory(isEnabled: song != nil) {
                if let song { Mini(song: song) }
            }
        } else {
            // Keep navigation and search state intact on 26.0 when the first track starts.
            content.safeAreaInset(edge: .bottom, spacing: 0) {
                if let song {
                    Mini(song: song).glassEffect().padding(.horizontal)
                }
            }
        }
    }
}

struct Cover: View {
    let url: String
    var body: some View {
        Color.indigo.opacity(0.12).aspectRatio(1, contentMode: .fit)
            .overlay {
                if url.hasPrefix("asset://localhost/"), let file = url.removingPercentEncoding?.split(separator: "/").last,
                   let image = UIImage(contentsOfFile: URL.applicationSupportDirectory.appending(path: "covers").appendingPathComponent(String(file)).path) {
                    Image(uiImage: image).resizable().scaledToFill()
                } else {
                AsyncImage(url: URL(string: url)) { image in
                    image.resizable().scaledToFill()
                } placeholder: { Image(systemName: "music.note").foregroundStyle(.secondary) }
                }
            }
            .clipShape(RoundedRectangle(cornerRadius: 10))
    }
}

struct TrackMenu: View {
    @Environment(Music.self) var music
    let song: Track
    var body: some View {
        let data = ["track": song.payload]
        Button("Lire ensuite", systemImage: "text.insert") { music.command("add", ["track": song.payload, "playNext": true]) }
        Button("Ajouter à la file", systemImage: "text.append") { music.command("add", data) }
        Button(music.library.favorites.contains(song) ? "Retirer des favoris" : "Ajouter aux favoris", systemImage: "heart") { music.update("favorite", data) }
        Menu("Ajouter à une playlist", systemImage: "plus") {
            ForEach(music.library.lists, id: \.pid) { list in
                Button(list.name) { music.update("append", ["track": song.payload, "pid": list.pid]) }
            }
        }.disabled(music.library.lists.isEmpty)
        if music.library.files.contains(where: { $0.track.id == song.id && $0.state == 3 }) {
            Button("Supprimer le téléchargement", systemImage: "trash", role: .destructive) { music.update("delete", data) }
        } else if song.downloadable {
            Button("Télécharger", systemImage: "arrow.down.circle") { music.download([song]) }
        }
        if !song.id.contains(":") {
            Button("Radio", systemImage: "radio") {
                Task {
                    if let tracks: [Track] = await music.read("radio", ["arg":song.id]), !tracks.isEmpty {
                        music.playAll(tracks)
                    }
                }
            }
            ShareLink(item: "https://music.youtube.com/watch?v=" + song.id)
        }
    }
}

struct Tracks: View {
    @Environment(Music.self) var music
    let items: [Track]
    var query = ""
    var body: some View {
        ForEach(items.indices, id: \.self) { i in
            if items[i].matches(query) {
            let song = items[i]
            HStack {
                Button { music.play(items,i) } label: {
                    HStack {
                        Cover(url: song.cover).frame(width: 48)
                        VStack(alignment: .leading) {
                            Text(song.title).font(.headline)
                            Text(song.artist).foregroundStyle(.secondary).font(.subheadline)
                        }.lineLimit(1)
                        Spacer()
                    }.contentShape(Rectangle())
                }.buttonStyle(.plain)
                Menu { TrackMenu(song: song) } label: { Image(systemName: "ellipsis").frame(width: 44,height: 44) }
            }.contextMenu { TrackMenu(song: song) }
            .swipeActions(edge: .leading) { Button("Lire ensuite") { music.command("add", ["track":song.payload,"playNext":true]) } }
            }
        }
    }
}

struct Results: View {
    @Environment(Music.self) var music
    let items: [ResultItem]
    var body: some View {
        Tracks(items: items.compactMap(\.track))
        ForEach(items.indices, id: \.self) { index in
            let item = items[index]
            if let id = item.browseId {
                NavigationLink { Detail(id: id, artist: item.type == "artist" || item.isAlbum == false).navigationTitle(item.title) } label: {
                    HStack {
                        Cover(url: item.thumbnail ?? "").frame(width: 52)
                        Text(item.title).font(.headline)
                    }
                }
                .contextMenu {
                    if music.library.saved.contains(where: { $0.browseId == id }) {
                        Button("Retirer de la bibliothèque") { music.update("unsave", ["arg": id]) }
                    } else if item.type != "playlist" {
                        Button("Enregistrer") {
                            let value: [String: Any] = ["browseId": id, "title": item.title, "subtitle": item.subtitle ?? "", "thumbnail": item.thumbnail ?? "", "isAlbum": item.type == "album", "addedAt": Int(Date.now.timeIntervalSince1970 * 1000)]
                            music.update("save", ["item": value])
                        }
                    }
                }
            }
        }
    }
}
struct Shelves: View {
    let items: [Shelf]
    var body: some View {
        ForEach(items.indices, id: \.self) { i in
            Section(items[i].title) { Results(items: items[i].items) }
        }
    }
}
struct Detail: View {
    @Environment(Music.self) var music
    let id: String
    let artist: Bool
    @State private var shelves = [Shelf]()
    @State private var page: CollectionPage?
    var body: some View {
        List {
            if let page, !page.tracks.isEmpty {
                if page.isAlbum { AlbumPlaylistMenu(page: page) }
                NavigationLink("Actions et recherche") { SongList(title: "Titres", songs: page.tracks) }
                Tracks(items: page.tracks)
            }
            Shelves(items: shelves)
        }
        .task {
            #if targetEnvironment(simulator)
            if id == "fixture" && ProcessInfo.processInfo.arguments.contains("-album") {
                page = await testAlbum()
                return
            }
            #endif
            if artist { shelves = await music.read("artist", ["arg": id]) ?? [] }
            else { page = await music.read("collection", ["arg": id]) }
        }
    }

    #if targetEnvironment(simulator)
    private func testAlbum() async -> CollectionPage {
        let songs = ["Lumière", "La traversée", "Rivage"].enumerated().map { index, title in
            Track(id: "fixture-\(index)", title: title, artist: "Solstice", cover: "", durationMs: 180000)
        }
        guard let pid: Int = await music.read("create", ["arg": "Test album"]) else {
            preconditionFailure("Création impossible")
        }
        let first = await music.append(songs, to: pid)
        let again = await music.append(songs, to: pid)
        let rows: [Entry]? = await music.read("playlist", ["pid": pid])
        let _: Bool? = await music.read("dropList", ["pid": pid])
        await music.refresh()
        precondition(first == songs.count && again == 0 && rows?.map(\.track.id) == songs.map(\.id))
        try! Data("OK".utf8).write(to: URL.documentsDirectory.appending(path: "album-test.txt"))
        return CollectionPage(title: "Solstice", isAlbum: true, tracks: songs)
    }
    #endif
}

private struct AlbumPlaylistMenu: View {
    @Environment(Music.self) private var music
    let page: CollectionPage
    @State private var creating = false
    @State private var name = ""
    @State private var saving = false
    @State private var feedback: String?

    private var trimmedName: String { name.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        Menu("Ajouter l’album à une playlist", systemImage: "text.badge.plus") {
            Button("Nouvelle playlist", systemImage: "plus") {
                name = page.title
                creating = true
            }
            ForEach(music.library.lists, id: \.pid) { list in
                Button(list.name) { add(to: list) }
            }
        }
        .disabled(saving)
        .alert("Nouvelle playlist", isPresented: $creating) {
            TextField("Nom de la playlist", text: $name)
            Button("Annuler", role: .cancel) {}
            Button("Créer") { add(to: nil) }.disabled(trimmedName.isEmpty)
        }
        if let feedback { Text(feedback).font(.footnote).foregroundStyle(.secondary) }
    }

    private func add(to list: Playlist?) {
        guard !saving else { return }
        let title = list?.name ?? trimmedName
        saving = true
        feedback = nil
        Task {
            defer { saving = false }
            let pid: Int
            if let list {
                pid = list.pid
            } else {
                guard let created: Int = await music.read("create", ["arg": title]) else { return }
                pid = created
            }
            guard let count = await music.append(page.tracks, to: pid) else { return }
            switch count {
            case 0: feedback = "Tous les titres sont déjà dans « \(title) »."
            case 1: feedback = "1 titre ajouté à « \(title) »."
            default: feedback = "\(count) titres ajoutés à « \(title) »."
            }
        }
    }
}

struct Search: View {
    @Environment(Music.self) var music
    @State private var query = ""
    @State private var filter = 0
    @State private var results = [ResultItem]()
    var body: some View {
        List {
            Picker("Catégorie", selection: $filter) {
                Text("Titres").tag(0)
                Text("Albums").tag(1)
                Text("Artistes").tag(2)
                Text("Playlists").tag(3)
                ForEach(music.sources.indices, id: \.self) { i in Text(music.sources[i].name).tag(i+4) }
            }.pickerStyle(.menu)
            Results(items: results)
        }
        .navigationTitle("Recherche").searchable(text: $query)
        .task(id: "\(filter):\(query)") {
            guard !query.isEmpty else { results = []; return }
            do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
            results = []
            if filter >= 4 {
                guard music.sources.indices.contains(filter-4) else { filter = 0; return }
                let params = ["arg":query,"id":music.sources[filter-4].id]
                if let found: [ResultItem] = await music.read("addon", params) { results = found }
            } else if let found: [ResultItem] = await music.read("search", ["arg": query, "pid": filter]) {
                results = found
            }
        }
    }
}
