import SwiftUI

@main struct UnisonApp: App {
    @AppStorage("appearance") var appearance = 0
    @State private var music = Music()
    var body: some Scene {
        WindowGroup {
            Group {
                if music.ready { Root() } else { ProgressView("Unison") }
            }
            .environment(music)
            .preferredColorScheme(appearance == 0 ? nil : (appearance == 1 ? .light : .dark))
            .tint(.indigo)
            .task { await music.start() }
            .alert("Unison", isPresented: Binding(get: { music.error != nil }, set: { _ in music.error = nil })) {
                Button("OK") { music.error = nil }
            } message: { Text(music.error ?? "") }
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
                        NavigationLink { Settings() } label: { Label("Réglages", systemImage: "gearshape") }
                    }
                }
            }
            Tab("Bibliothèque", systemImage: "books.vertical.fill") { NavigationStack { CollectionView() } }
            Tab(role: .search) { NavigationStack { Search() } }
        }
        .modifier(PlayerAccessory(song: music.track))
        .sheet(isPresented: $model.expanded) {
            Player().presentationDragIndicator(.visible)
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
                AsyncImage(url: URL(string: url)) { image in
                    image.resizable().scaledToFill()
                } placeholder: { Image(systemName: "music.note").foregroundStyle(.secondary) }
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
        } else {
            Button("Télécharger", systemImage: "arrow.down.circle") { music.update("download", data) }
        }
    }
}

struct Tracks: View {
    @Environment(Music.self) var music
    let items: [Track]
    var body: some View {
        ForEach(items.indices, id: \.self) { i in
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
    @State private var tracks = [Track]()
    var body: some View {
        List { Tracks(items: tracks); Shelves(items: shelves) }
            .task {
                if artist { shelves = await music.read("artist", ["arg": id]) ?? [] }
                else { tracks = await music.read("collection", ["arg": id]) ?? [] }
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
            }.pickerStyle(.segmented)
            Results(items: results)
        }
        .navigationTitle("Recherche").searchable(text: $query)
        .task(id: "\(filter):\(query)") {
            guard !query.isEmpty else { results = []; return }
            do { try await Task.sleep(for: .milliseconds(350)) } catch { return }
            if let found: [ResultItem] = await music.read("search", ["arg": query, "pid": filter]) { results = found }
        }
    }
}
