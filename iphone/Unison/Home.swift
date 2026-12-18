import SwiftUI

struct Home: View {
    @Environment(Music.self) var music
    var mix: [Track] {
        var seen = Set<String>()
        let offline = music.library.files.filter { $0.state == 3 }.map(\.track)
        return (music.library.favorites + offline + music.library.history.map(\.track))
            .filter { seen.insert($0.id).inserted }
    }

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 22) {
                HStack {
                    Button {
                        music.play(mix.shuffled(), 0)
                    } label: {
                        Label("Mon mix", systemImage: "shuffle").frame(maxWidth: .infinity)
                    }.buttonStyle(.glassProminent).disabled(mix.isEmpty)
                    NavigationLink {
                        Together()
                    } label: {
                        Label("Ensemble", systemImage: "person.2.wave.2").frame(maxWidth: .infinity)
                    }.buttonStyle(.glass)
                }.controlSize(.large).padding(.horizontal)
                if !music.library.history.isEmpty {
                    Text("Réécouter").font(.title2.bold()).padding(.horizontal)
                    let recent = music.library.history.prefix(10).map(\.track)
                    ScrollView(.horizontal) {
                        LazyHStack(alignment: .top) {
                            ForEach(recent.indices, id: \.self) { i in
                                Button { music.play(recent, i) } label: {
                                    Tile(url: recent[i].cover, title: recent[i].title, subtitle: recent[i].artist)
                                }.contextMenu { TrackMenu(song: recent[i]) }
                            }
                        }.padding(.horizontal)
                    }
                }
                ForEach(music.home.indices, id: \.self) { i in
                    Rail(shelf: music.home[i])
                }
                if music.home.isEmpty {
                    if music.loading { ProgressView().frame(maxWidth: .infinity) }
                    else {
                        ContentUnavailableView {
                            Label("Catalogue indisponible", systemImage: "music.note")
                        } actions: {
                            Button("Réessayer") { Task { await music.loadHome() } }
                            NavigationLink("Mes téléchargements") { Downloads() }
                        }
                    }
                }
            }.padding(.vertical).buttonStyle(.plain)
        }.scrollIndicators(.hidden)
    }
}

private struct Rail: View {
    @Environment(Music.self) var music
    let shelf: Shelf
    var body: some View {
        VStack(alignment: .leading) {
            NavigationLink {
                List { Results(items: shelf.items) }.navigationTitle(shelf.title)
            } label: {
                HStack {
                    Text(shelf.title).font(.title2.bold())
                    Image(systemName: "chevron.right").foregroundStyle(.secondary)
                }
            }.padding(.horizontal)
            ScrollView(.horizontal) {
                LazyHStack(alignment: .top, spacing: 14) {
                    ForEach(shelf.items.indices, id: \.self) { i in
                        let item = shelf.items[i]
                        if let song = item.track {
                            Button {
                                let songs = shelf.items.compactMap(\.track)
                                music.play(songs, songs.firstIndex(of: song) ?? 0)
                            } label: {
                                Tile(url: song.cover, title: song.title, subtitle: song.artist)
                            }.contextMenu { TrackMenu(song: song) }
                        } else if let id = item.browseId {
                            NavigationLink {
                                Detail(id: id, artist: item.type == "artist").navigationTitle(item.title)
                            } label: {
                                Tile(url: item.thumbnail ?? "", title: item.title, subtitle: item.subtitle ?? "")
                            }
                        }
                    }
                }.scrollTargetLayout().padding(.horizontal)
            }.scrollTargetBehavior(.viewAligned)
        }
    }
}

private struct Tile: View {
    let url, title, subtitle: String
    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            Cover(url: url).frame(width: 154,height: 154)
            Text(title).font(.headline)
            Text(subtitle).font(.subheadline).foregroundStyle(.secondary)
        }.lineLimit(1).frame(width: 154, alignment: .leading)
    }
}
