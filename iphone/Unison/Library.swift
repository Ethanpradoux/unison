import SwiftUI

struct CollectionView: View {
    @Environment(Music.self) var music
    @State private var name = ""
    var body: some View {
        List {
            NavigationLink("Favoris") { List { Tracks(items: music.library.favorites) }.navigationTitle("Favoris") }
            NavigationLink("Historique") { List { Tracks(items: music.library.history.map(\.track)) }.navigationTitle("Historique") }
            NavigationLink("Téléchargements") { Downloads() }
            NavigationLink("Ensemble") { Together() }
            Section("Albums et artistes") { Results(items: music.library.saved) }
            Section("Playlists") {
                HStack {
                    TextField("Nouvelle playlist", text: $name)
                    Button("Créer") {
                        music.update("create", ["arg": name])
                        name = ""
                    }.disabled(name.isEmpty)
                }
                ForEach(music.library.lists, id: \.pid) { list in
                    NavigationLink(list.name) { PlaylistView(list: list) }
                }
            }
        }.navigationTitle("Bibliothèque").refreshable { await music.refresh() }
    }
}

struct PlaylistView: View {
    @Environment(Music.self) var music
    let list: Playlist
    @State private var rows = [Entry]()
    var body: some View {
        List { Tracks(items: rows.map(\.track)) }
            .navigationTitle(list.name)
            .task { rows = await music.read("playlist", ["pid": list.pid]) ?? [] }
    }
}

struct Downloads: View {
    @Environment(Music.self) var music
    var body: some View {
        List {
            ForEach(music.library.files.filter { $0.state != 3 }, id: \.track.id) { file in
                HStack {
                    Text(file.track.title)
                    Spacer()
                    if file.state == 4 {
                        Button("Réessayer") { music.update("download", ["track": file.track.payload]) }
                    } else { ProgressView() }
                }
            }
            Tracks(items: music.library.files.filter { $0.state == 3 }.map(\.track))
        }.navigationTitle("Téléchargements")
    }
}

struct Settings: View {
    @AppStorage("appearance") var appearance = 0
    var body: some View {
        Form {
            Picker("Apparence", selection: $appearance) {
                Text("Système").tag(0)
                Text("Clair").tag(1)
                Text("Sombre").tag(2)
            }
            NavigationLink("Gérer les téléchargements") { Downloads() }
            Link("Unison sur GitHub", destination: URL(string: "https://github.com/LuckyTheCookie/unison")!)
        }.navigationTitle("Réglages")
    }
}

struct Together: View {
    @Environment(Music.self) var music
    @State private var uri = ""
    var body: some View {
        Form {
            if music.playback.shared || !music.invite.isEmpty {
                if !music.invite.isEmpty { ShareLink(item: music.invite) }
                Button("Quitter", role: .destructive) { music.update("leave"); music.invite = "" }
            } else {
                Button("Créer une session") { Task { music.invite = await music.read("host") ?? "" } }
                Section("Rejoindre une session") {
                    TextField("Lien d’invitation", text: $uri).textInputAutocapitalization(.never).autocorrectionDisabled()
                    Button("Rejoindre") { music.update("join", ["arg": uri]) }.disabled(uri.isEmpty)
                }
            }
        }.navigationTitle("Ensemble")
    }
}
