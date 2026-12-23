import SwiftUI

struct SharedGame: Decodable {
    struct Config: Decodable { var teams: Bool?; var challenge: String? }
    var config: Config?
    struct Score: Decodable {
        let name, memberId: String
        let points: Int
        let history: [Bool]
        var lives: Int { max(0, 3 - history.filter { !$0 }.count) }
    }
    let deadlineMs, roundStartMs, blitzUsedMs: Int
    struct Round: Decodable {
        let choices: [String]
        let correct: Int
        let track: Track
        var prompt: String?
        var offsetMs: Int?
    }
    let round: Int
    let rounds: [Round]
    let phase: String
    let scores: [Score]
}

struct BlindSetup: View {
    @Environment(Music.self) var music
    let songs: [Track]
    @State private var mode = "Titres"
    @State private var preparing = false
    private var challenge: String {
        switch mode {
        case "Blitz": "blitz"
        case "Pixel": "pixel"
        case "Survie": "survival"
        default: ""
        }
    }
    private var artists: Bool { mode == "Artistes" }
    private var expert: Bool { mode == "Expert" || mode == "Paroles + Expert" }
    @State private var teams = false
    @State private var faster = false
    @State private var count = 10
    @State private var seconds = 20
    @State private var showShared = false
    @State private var showSolo = false
    @State private var rounds = [SharedGame.Round]()
    private func question(_ song: Track) async -> SharedGame.Round? {
        guard let lyrics: Lyrics = await music.read("lyrics", ["track":song.payload], quiet:true) else { return nil }
        var seen = Set<String>()
        var candidates = [(String, String, Int)]()
        for line in lyrics.lines.shuffled() where line.text.count <= 110 {
            let words = line.text.split { !$0.isLetter && $0 != "’" && $0 != "'" && $0 != "-" }
            let offset = max(0, line.timeMs - 1500)
            guard words.count >= 4, let last = words.last, last.count >= 2,
                  song.durationMs == 0 || offset + seconds * 1000 + 7000 <= song.durationMs,
                  seen.insert(last.lowercased()).inserted else { continue }
            candidates.append((String(last), String(line.text[..<last.startIndex]) + "____", offset))
            if candidates.count == 4 { break }
        }
        guard candidates.count == 4 else { return nil }
        let choices = candidates.map { $0.0 }.shuffled()
        let (answer, prompt, offset) = candidates[0]
        return SharedGame.Round(choices: choices, correct: choices.firstIndex(of: answer) ?? 0,
                                track: song, prompt: prompt, offsetMs: offset)
    }

    func start() async {
        defer { preparing = false }
        let shared = music.playback.shared
        if mode == "Imposteur" && (!shared || music.playback.members.count < 3 || count < 2) {
            music.error = "Il faut trois joueurs et au moins deux manches."
            return
        }
        var seen = Set<String>()
        var covers = Set<String>()
        func label(_ song: Track) -> String {
            if mode == "Pixel" { return (song.album ?? "").trimmingCharacters(in: .whitespacesAndNewlines) }
            return artists ? song.artist : song.title
        }
        let pool = songs.shuffled().filter { song in
            if shared && song.id.hasPrefix("local:") { return false }
            if mode == "Pixel" && (label(song).isEmpty || song.cover.isEmpty || !covers.insert(song.cover).inserted) { return false }
            return seen.insert(label(song).lowercased()).inserted
        }
        guard pool.count >= 4 else {
            music.error = "Il faut au moins quatre réponses différentes."
            return
        }
        let answers = pool.map(label)
        rounds = pool.prefix(mode == "Blitz" ? 50 : count).map { track in
            let correct = label(track)
            let options = ([correct] + answers.filter { $0 != correct }.shuffled().prefix(3)).shuffled()
            return SharedGame.Round(choices: options, correct: options.firstIndex(of: correct) ?? 0, track: track)
        }
        if mode == "Paroles" || mode == "Paroles + Expert" {
            var prepared = [SharedGame.Round]()
            // Un titre sans paroles exploitables est remplacé par un autre, sans chercher indéfiniment.
            for song in pool.prefix(count * 4) where prepared.count < count {
                if let q = await question(song) { prepared.append(q) }
                if Task.isCancelled { return }
            }
            guard !prepared.isEmpty else { music.error = "Aucune parole exploitable"; return }
            rounds = prepared
        }
        guard shared == music.playback.shared else { return }
        if shared || !challenge.isEmpty {
            let config: [String: Any] = [
                "rounds": rounds.count, "clipSeconds": mode == "Blitz" ? 10 : seconds,
                "artistOnly": artists, "expert": expert, "challenge": challenge,
                "faster": challenge.isEmpty && faster, "teams": shared && teams,
                "impostor": mode == "Imposteur"
            ]
            let payload: [[String:Any]] = rounds.map { ["choices":$0.choices,"correct":$0.correct,"track":$0.track.payload,"offsetMs":$0.offsetMs ?? ($0.track.durationMs / 3),"prompt":$0.prompt ?? ""] }
            Task {
                let started: Bool? = await music.read("sharedBlind", ["config":config,"rounds":payload])
                showShared = started == true
            }
        } else {
            Task {
                let started: Bool? = await music.read("blind")
                showSolo = started == true
            }
        }
    }
    var body: some View {
        Form {
            if mode != "Blitz" {
                Stepper("\(count) manches maximum", value: $count, in: 1...50)
                Stepper("\(seconds) secondes", value: $seconds, in: 10...45, step: 5)
            }
            Picker("Mode", selection: $mode) {
                ForEach(["Titres", "Artistes", "Expert", "Paroles", "Paroles + Expert", "Imposteur", "Blitz", "Pixel", "Survie"], id: \.self) { Text($0) }
            }
            if mode == "Paroles + Expert" { Text("Écris le mot manquant sans proposition de réponse.") }
            if mode == "Paroles" { Text("Complète le dernier mot. Les titres sans paroles exploitables sont ignorés.") }
            if mode == "Imposteur" { Text("Au moins trois joueurs au casque. Discutez puis votez pour la personne qui entend un autre morceau.") }
            if music.playback.shared { Toggle("Deux équipes", isOn: $teams) }
            if challenge.isEmpty { Toggle("Accélérer à chaque manche", isOn: $faster) }
            if mode == "Blitz" { Text("30 secondes de jeu, 5 secondes maximum par titre.") }
            if mode == "Pixel" { Text("Devine l’album avec sa pochette de moins en moins pixelisée. Il faut quatre albums avec des pochettes différentes.") }
            if mode == "Survie" { Text("Trois vies. Une erreur ou un délai dépassé coûte une vie. Les manches raccourcissent.") }
            if preparing { ProgressView("Préparation…") }
            Button(music.playback.shared ? "Lancer en groupe" : "Jouer en solo") { preparing = true }
        }.disabled(preparing).task(id: preparing) {
            if preparing { await start() }
        }.navigationTitle("Blind Test")
            .navigationDestination(isPresented: $showShared) { SharedRound() }
            .fullScreenCover(isPresented: $showSolo, onDismiss: { music.update("endBlind") }) {
                SoloRound(rounds: rounds, duration: seconds, faster: faster, expert: expert)
            }
    }
}

struct SoloRound: View {
    @Environment(Music.self) var music
    @Environment(\.dismiss) var dismiss
    let rounds: [SharedGame.Round]
    let duration: Int
    let faster, expert: Bool
    @State private var index = 0
    @State private var remaining = 0
    @State private var text = ""
    @State private var score = 0
    @State private var reveal = false
    @State private var ready = false
    var limit: Int { max(3, duration - (faster ? 2 * index : 0)) }
    func answer(_ correct: Bool) {
        guard ready, !reveal else { return }
        if correct { score += 100 + 900 * remaining / limit }
        reveal = true
        music.command("pause")
    }
    var body: some View {
        VStack(spacing: 20) {
            Text("\(score) points").font(.largeTitle.bold())
            if rounds.indices.contains(index) {
                let q = rounds[index]
                Text("Manche \(index+1) / \(rounds.count) · \(remaining) s")
                if reveal {
                    Text(q.choices[q.correct]).font(.title2)
                    Button("Continuer") { ready = false; reveal = false; index += 1 }
                } else if ready {
                    if let prompt = q.prompt { Text(prompt).font(.headline) }
                    if expert {
                        TextField(q.prompt == nil ? "Titre" : "Mot manquant", text: $text).textFieldStyle(.roundedBorder)
                        Button("Valider") {
                            let input = text
                            Task {
                                let ok: Bool? = await music.read("matches", ["input": input, "title": q.choices[q.correct]])
                                answer(ok == true)
                            }
                        }
                    } else {
                        ForEach(q.choices.indices, id: \.self) { i in Button(q.choices[i]) { answer(i == q.correct) } }
                    }
                } else { ProgressView() }
            } else { Text("Partie terminée") }
            Button("Quitter", role: .cancel) { dismiss() }
        }.padding().buttonStyle(.glass)
            .task(id: index) {
                guard rounds.indices.contains(index) else { return }
                let song = rounds[index].track
                text = ""
                remaining = limit
                guard let _: String = await music.read("clip", ["track":song.payload,"pid":rounds[index].offsetMs ?? (song.durationMs/3)]) else { dismiss(); return }
                ready = true
                while !reveal && remaining > 0 {
                    do { try await Task.sleep(for: .seconds(1)) } catch { return }
                    if !reveal { remaining -= 1 }
                }
                if !reveal { answer(false) }
            }
    }
}

private struct ChallengeHint: View {
    let game: SharedGame
    let cover: String
    let offset: Int

    var body: some View {
        TimelineView(.periodic(from: .now, by: 0.2)) { clock in
            let now = Int(clock.date.timeIntervalSince1970 * 1000) + offset
            let elapsed = max(0, now - game.roundStartMs)
            let duration = max(1, game.deadlineMs - game.roundStartMs)
            let left = max(0, duration - elapsed)
            if game.config?.challenge == "blitz" {
                Text("Blitz · \(max(0, 30999 - game.blitzUsedMs - elapsed) / 1000) s")
            }
            if game.config?.challenge == "pixel" {
                let pixels = CGFloat(6 << min(4, elapsed * 5 / duration))
                AsyncImage(url: URL(string: cover)) { image in
                    let art = image.resizable().frame(width: pixels, height: pixels)
                    if let bitmap = ImageRenderer(content: art).uiImage {
                        Image(uiImage: bitmap).interpolation(.none).resizable()
                    }
                } placeholder: { ProgressView() }
                .frame(width: 144, height: 144)
                Text("Quel album ?")
            }
            ProgressView(value: Double(left), total: Double(duration))
        }
    }
}

struct SharedRound: View {
    @Environment(Music.self) var music
    @State private var text = ""
    @State private var submitted: Int?
    var body: some View {
        List {
            if let game = music.playback.blind {
                if game.phase != "DONE", game.rounds.indices.contains(game.round) {
                    let round = game.rounds[game.round]
                    let lives = game.scores.first { $0.memberId == music.playback.myId }?.lives ?? 3
                    let survival = game.config?.challenge == "survival"
                    Section("Manche \(game.round + 1)") {
                        if survival { Text(lives == 0 ? "Éliminé · spectateur" : "♥ \(lives)") }
                        if game.phase == "GUESS", music.playback.playing, !(game.config?.challenge ?? "").isEmpty {
                            ChallengeHint(game: game, cover: round.track.cover, offset: music.playback.clockOffset ?? 0)
                        }
                        if let prompt = round.prompt, !prompt.isEmpty { Text(prompt).font(.headline) }
                        if game.phase == "REVEAL" {
                            if !(round.prompt ?? "").isEmpty && round.choices.indices.contains(round.correct) {
                                Text(round.choices[round.correct]).bold()
                            }
                            if game.config?.challenge == "pixel" { Text(round.track.album ?? "").bold() }
                            Text(round.track.title + " · " + round.track.artist)
                        } else if !music.playback.playing { Text("Prépare-toi…") }
                        else if survival && lives == 0 { Text("Partie en cours") }
                        else if submitted == game.round { Text("Réponse envoyée") }
                        else if round.choices.isEmpty {
                            TextField((round.prompt ?? "").isEmpty ? "Titre" : "Mot manquant", text: $text)
                            Button("Valider") {
                                music.command("blindAnswer", ["round":game.round,"choice":-1,"text":text])
                                text = ""
                                submitted = game.round
                            }
                        } else {
                            ForEach(round.choices.indices, id: \.self) { i in
                                Button(round.choices[i]) {
                                    music.command("blindAnswer", ["round":game.round,"choice":i])
                                    submitted = game.round
                                }
                            }
                        }
                    }
                }
                if game.config?.teams == true { TeamScores(scores: game.scores) }
                Section("Classement") {
                    ForEach(game.scores.sorted { $0.points > $1.points }, id: \.memberId) { score in
                        LabeledContent(score.name, value: "\(score.points)")
                    }
                }
                if !music.invite.isEmpty || !music.playback.shared { Button("Terminer") { music.update("endShared") } }
            } else { Text("Aucune partie en cours") }
        }.navigationTitle("Blind Test")
    }
}

struct Wrapped: View {
    struct Play: Decodable {
        let title, artist, trackId: String
        let playedAt, durationMs: Int
        var date: Date { Date(timeIntervalSince1970: Double(playedAt)/1000) }
    }
    @Environment(Music.self) var music
    @State private var events = [Play]()
    @State private var annual = false
    @State private var period = ""
    @State private var story: WrappedCard?
    @State private var quiz: WrappedCard?
    @State private var link = ""
    @AppStorage("wrappedName") private var displayName = "Un ami"
    func key(_ play: Play) -> String {
        let c = Calendar.current.dateComponents([.year,.month], from: play.date)
        return annual ? String(c.year ?? 0) : String(format: "%04d-%02d", c.year ?? 0, c.month ?? 0)
    }
    var body: some View {
        let grouped = Dictionary(grouping: events, by: key)
        let dates = grouped.keys.sorted(by: >)
        let plays = grouped[period] ?? []
        let card = WrappedCard.make(plays, period: period, name: displayName)
        let tracks = Dictionary(grouping: plays, by: \.trackId).values.sorted { $0.count > $1.count }
        let artists = Dictionary(grouping: plays, by: \.artist).sorted { $0.value.count > $1.value.count }
        List {
            Picker("Bilan", selection: $annual) {
                Text("Mensuel").tag(false)
                Text("Annuel").tag(true)
            }.pickerStyle(.segmented)
            if dates.isEmpty { Text("Tes écoutes apparaîtront ici.") }
            else {
                Picker("Période", selection: $period) { ForEach(dates, id: \.self) { Text($0) } }
                Text("\(plays.count) écoutes").font(.largeTitle.bold())
                Text("Durée estimée · \(card.m) min")
                if !plays.isEmpty {
                    Button("Voir mes stories", systemImage: "play.rectangle") { story = card }
                    Button("Jouer au quiz", systemImage: "questionmark.circle") { quiz = card }
                    Section("Défier mes amis") {
                        TextField("Pseudo", text: $displayName)
                        Text("Le lien contient ton pseudo, tes statistiques et tes cinq premiers titres et artistes.").font(.caption)
                        if !link.isEmpty {
                            ShareLink(item: "Devine mon Wrapped Unison · " + link)
                        }
                    }
                }
                Section("Artistes") {
                    ForEach(artists.prefix(10), id: \.key) { artist in LabeledContent(artist.key, value: "\(artist.value.count)") }
                }
                Section("Titres") {
                    ForEach(tracks.prefix(10).indices, id: \.self) { i in
                        LabeledContent(tracks[i].first?.title ?? "", value: "\(tracks[i].count)")
                    }
                }
                ShareLink(item: "Unison Wrapped · \(period) · \(plays.count) écoutes · \(artists.first?.key ?? "")")
            }
        }.navigationTitle("Wrapped")
            .task { events = await music.read("wrap") ?? [] }
            .task(id: card.id) {
                link = ""
                guard !plays.isEmpty, let data = try? JSONEncoder().encode(card),
                      let payload = try? JSONSerialization.jsonObject(with: data) else { return }
                if let url: String = await music.read("quiz", ["card":payload]) { link = url }
            }
            .fullScreenCover(item: $story) { Stories(card: $0) }
            .fullScreenCover(item: $quiz) { WrappedQuiz(card: $0) }
            .onChange(of: dates, initial: true) { period = dates.first ?? "" }
    }
}
