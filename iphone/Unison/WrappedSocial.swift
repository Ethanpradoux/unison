import SwiftUI

// Les clés courtes sont celles des cartes Wrapped v1 Android et PC.
struct WrappedCard: Codable, Identifiable {
    var id: String { p + n }
    let n, p: String
    let m, c, r: Int
    let a, t, u: [String]
    let h, d, s: Int
    let e: String
    var valid: Bool {
        guard p.range(of: #"^(20[0-9]{2}|21[0-9]{2}|2200)(-([1-9]|0[1-9]|1[0-2]))?$"#, options: .regularExpression) != nil else { return false }
        return [m,c,r].allSatisfy { (0...10_000_000).contains($0) } &&
            (0...23).contains(h) && (1...7).contains(d) && (0...366).contains(s) &&
            [a,t,u].allSatisfy { $0.count <= 5 && $0.allSatisfy { $0.count <= 80 } } && n.count <= 24
    }
    static func make(_ events: [Wrapped.Play], period: String, name: String) -> Self {
        let plays = events.sorted { $0.playedAt < $1.playedAt }
        let cal = Calendar.current
        let artists = Dictionary(grouping: plays, by: \.artist).sorted {
            $0.value.count == $1.value.count ? $0.key < $1.key : $0.value.count > $1.value.count
        }
        let tracks = Dictionary(grouping: plays, by: \.trackId).sorted {
            $0.value.count == $1.value.count ? $0.key < $1.key : $0.value.count > $1.value.count
        }
        let top = tracks.prefix(5).compactMap { $0.value.first }
        var ms = 0, streak = 0, run = 0
        var hours = Array(repeating: 0, count: 24)
        var days = Array(repeating: 0, count: 7)
        var previous: Date?
        for (i, play) in plays.enumerated() {
            let duration = play.durationMs > 0 ? play.durationMs : 180000
            ms += i+1 < plays.count ? min(duration, plays[i+1].playedAt - play.playedAt) : duration
            hours[cal.component(.hour, from: play.date)] += 1
            days[(cal.component(.weekday, from: play.date)+5)%7] += 1
            let day = cal.startOfDay(for: play.date)
            if day != previous {
                let consecutive = previous.flatMap { cal.date(byAdding: .day, value: 1, to: $0) } == day
                run = consecutive ? run + 1 : 1
                streak = max(streak, run)
                previous = day
            }
        }
        let total = plays.count
        let persona: String
        if (tracks.first?.value.count ?? 0) >= max(8,total/10) { persona = "Repeater" }
        else if artists.count > 1 && (artists.first?.value.count ?? 0)*100 >= total*35 { persona = "Loyal" }
        else if (hours[23]+hours.prefix(5).reduce(0,+))*100 >= total*40 { persona = "NightOwl" }
        else if hours[5...8].reduce(0,+)*100 >= total*35 { persona = "EarlyBird" }
        else if artists.count >= 15 && artists.count*100 >= total*60 { persona = "Explorer" }
        else if let date = plays.first?.date, let span = cal.range(of: .day, in: period.count == 4 ? .year : .month, for: date), streak*100 >= span.count*35 { persona = "Marathon" }
        else { persona = "Balanced" }
        return Self(n: String(name.prefix(24)), p: period, m: ms/60000, c: total, r: artists.count,
                    a: artists.prefix(5).map { String($0.key.prefix(80)) },
                    t: top.map { String($0.title.prefix(80)) }, u: top.map { String($0.artist.prefix(80)) },
                    h: hours.firstIndex(of: hours.max() ?? 0) ?? 0,
                    d: (days.firstIndex(of: days.max() ?? 0) ?? 0)+1, s: streak, e: persona)
    }
}

struct Stories: View {
    @Environment(\.dismiss) var dismiss
    @Environment(\.accessibilityReduceMotion) var reduceMotion
    @Environment(\.scenePhase) var phase
    let card: WrappedCard
    @State private var page = 0
    @State private var progress = 0
    @GestureState private var held = false
    var pages: [(String,String,String)] {
        [("Ta musique en chiffres", "\(card.m) min", "\(card.c) écoutes · " + card.p),
         ("Ton artiste préféré", card.a.first ?? "—", "\(card.r) artistes différents"),
         ("Ton titre phare", card.t.first ?? "—", card.u.first ?? ""),
         ("Ton heure de prédilection", "\(card.h) h", "\(card.s) jours consécutifs au maximum"),
         ("Ton top 5", card.t.enumerated().map { "\($0.offset+1). \($0.element)" }.joined(separator:"\n"), "Unison Wrapped")]
    }
    func move(_ step: Int) {
        if page + step >= pages.count { dismiss(); return }
        progress = 0
        withAnimation(reduceMotion ? nil : .spring) { page = max(0,page+step) }
    }
    var body: some View {
        let slide = pages[page]
        ZStack {
            LinearGradient(colors: [.black, [Color.indigo,.purple,.pink,.teal,.blue][page].opacity(0.85), .black],
                           startPoint: .topLeading, endPoint: .bottomTrailing).ignoresSafeArea()
            Circle().fill(.white.opacity(0.14)).blur(radius: 26).offset(x: page.isMultiple(of:2) ? 120 : -140,y: -100)
            VStack(spacing: 24) {
                HStack {
                    ForEach(pages.indices, id: \.self) { i in
                        ProgressView(value: i < page ? 1.0 : i == page ? Double(progress)/120 : 0).tint(.white)
                    }
                }
                HStack {
                    Text("UNISON   /   " + card.p).font(.caption.bold())
                    Spacer()
                    Button("Fermer", systemImage: "xmark") { dismiss() }.labelStyle(.iconOnly).buttonStyle(.glass)
                }
                Spacer()
                VStack(spacing: 20) {
                    Text(slide.0).font(.title3.bold())
                    Text(slide.1).font(.system(size: page == 4 ? 28 : 54, weight: .black, design: .rounded)).minimumScaleFactor(0.45)
                    Text(slide.2).font(.headline)
                }.multilineTextAlignment(.center).id(page).transition(.scale.combined(with:.opacity))
                Spacer()
                HStack {
                    Button("Retour") { move(-1) }.disabled(page == 0)
                    Spacer()
                    Button(page == pages.count-1 ? "Terminer" : "Suivant") { move(1) }
                }.buttonStyle(.glass)
            }.padding()
        }.foregroundStyle(.white).preferredColorScheme(.dark)
            .simultaneousGesture(DragGesture(minimumDistance: 0).updating($held) { _,state,_ in state = true })
            .task(id: page) {
                while progress < 120 {
                    do { try await Task.sleep(for: .milliseconds(50)) } catch { return }
                    if !held && phase == .active { progress += 1 }
                }
                move(1)
            }
    }
}

struct WrappedQuiz: View {
    struct Question {
        let title, answer: String
        let options: [String]
        init(_ title: String, _ answer: String, _ others: [String]) {
            self.title = title
            self.answer = answer
            options = ([answer] + Set(others).subtracting([answer]).shuffled().prefix(3)).shuffled()
        }
    }
    @Environment(\.dismiss) var dismiss
    let card: WrappedCard
    var close: (() -> Void)? = nil
    @State private var questions = [Question]()
    @State private var index = 0
    @State private var score = 0
    @State private var selected: String?
    func prepare() {
        var list = [Question]()
        if let artist = card.a.first, Set(card.a).count > 1 { list.append(Question("Quel artiste arrive en tête ?", artist, card.a)) }
        if let title = card.t.first, Set(card.t).count > 1 { list.append(Question("Quel titre a été le plus écouté ?", title, card.t)) }
        list.append(Question("Combien de minutes d’écoute ?", String(card.m), [card.m+12,card.m+38,card.m+104,max(0,card.m-15)].map { String($0) }))
        list.append(Question("À quelle heure le plus souvent ?", "\(card.h) h", [4,9,16].map { "\((card.h+$0)%24) h" }))
        let days = ["Lundi","Mardi","Mercredi","Jeudi","Vendredi","Samedi","Dimanche"]
        list.append(Question("Quel jour de la semaine ?", days[card.d-1], days))
        questions = list.shuffled()
        index = 0
        score = 0
        selected = nil
    }
    var body: some View {
        NavigationStack {
            VStack(spacing: 22) {
                Text(card.n + " · " + card.p).foregroundStyle(.secondary)
                if questions.indices.contains(index) {
                    let q = questions[index]
                    ProgressView(value: Double(index+1),total: Double(questions.count))
                    Text(q.title).font(.title.bold())
                    ForEach(q.options, id: \.self) { option in
                        Button {
                            selected = option
                            if option == q.answer { score += 1 }
                        } label: { Text(option).frame(maxWidth: .infinity) }
                        .buttonStyle(.glass).disabled(selected != nil)
                    }
                    if let selected {
                        Text(selected == q.answer ? "Bravo !" : "Bonne réponse · " + q.answer)
                        Button("Continuer") { self.selected = nil; index += 1 }
                    }
                } else {
                    Text("\(score) / \(questions.count)").font(.largeTitle.bold())
                    Button("Rejouer") { prepare() }
                }
            }.padding().navigationTitle("Quiz Wrapped")
                .toolbar { Button("Fermer") {
                    if let close { close() } else { dismiss() }
                } }
        }.onAppear { prepare() }
    }
}
