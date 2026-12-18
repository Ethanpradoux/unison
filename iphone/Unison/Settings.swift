import SwiftUI
import CoreImage.CIFilterBuiltins

struct Settings: View {
    @Environment(Music.self) var music
    @AppStorage("appearance") var appearance = 0
    @AppStorage("bass") var bass = 0
    @AppStorage("source") var source = 0
    @AppStorage("lite") var lite = false
    var body: some View {
        Form {
            NavigationLink("Compte Unison et synchronisation") { AccountView() }
            Section("Lecture") {
                Stepper("Renforcement des basses · \(bass)/5", value: $bass, in: 0...5)
                Picker("Source préférée", selection: $source) {
                    Text("YouTube Music").tag(0)
                    Text("JioSaavn").tag(1)
                }
                Toggle("Économiser les données", isOn: $lite)
                Toggle("Radio automatique", isOn: Binding(get: { music.playback.autoplay }, set: { music.command("autoplay", ["on":$0]) }))
            }
            Picker("Apparence", selection: $appearance) {
                Text("Système").tag(0)
                Text("Clair").tag(1)
                Text("Sombre").tag(2)
            }
            NavigationLink("Gérer les téléchargements") { Downloads() }
            Link("Versions d’Unison", destination: URL(string: "https://github.com/LuckyTheCookie/unison/releases")!)
        }.navigationTitle("Réglages")
            .onChange(of: bass) { music.configureAudio() }
            .onChange(of: source) { music.configureAudio() }
            .onChange(of: lite) { music.configureAudio() }
    }
}

struct AccountView: View {
    @Environment(Music.self) var music
    @State private var email = ""
    @State private var password = ""
    @State private var user = ""
    @State private var status = ""
    @State private var busy = false
    struct Report: Decodable { let plays, favorites, playlists: Int }
    func perform(_ action: String) {
        busy = true
        status = ""
        Task {
            defer { busy = false; password = "" }
            switch action {
            case "sync":
                if let result: Report = await music.read(action) {
                    status = "\(result.plays) écoutes, \(result.favorites) favoris et \(result.playlists) playlists"
                    await music.refresh()
                }
            case "logout":
                let _: Bool? = await music.read(action)
            default:
                if let signedIn: Bool = await music.read(action, ["arg": email, "password": password]), !signedIn {
                    status = "Confirme ton adresse par e-mail."
                }
            }
            user = await music.read("email") ?? ""
        }
    }
    var body: some View {
        Form {
            if user.isEmpty {
                TextField("E-mail", text: $email).textInputAutocapitalization(.never).keyboardType(.emailAddress).autocorrectionDisabled()
                SecureField("Mot de passe", text: $password)
                Button("Connexion") { perform("login") }
                Button("Créer un compte") { perform("signup") }
            } else {
                Text(user)
                Section("Fusionner les favoris, playlists et écoutes locaux avec le compte") {
                    Button("Synchroniser maintenant") { perform("sync") }
                }
                Button("Déconnexion") { perform("logout") }
            }
            if busy { ProgressView() }
            if !status.isEmpty { Text(status) }
        }.disabled(busy).navigationTitle("Compte Unison")
            .task { user = await music.read("email") ?? "" }
    }
}

struct Together: View {
    @Environment(Music.self) var music
    @State private var uri = ""
    var qr: UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(music.invite.utf8)
        guard let output = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: 6, y: 6)),
              let image = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: image)
    }
    var body: some View {
        Form {
            if music.playback.shared || !music.invite.isEmpty {
                if !music.invite.isEmpty {
                    if let qr { Image(uiImage: qr).interpolation(.none).resizable().scaledToFit().padding().background(.white) }
                    ShareLink(item: music.invite)
                } else {
                    Button("Continuer ici avec la file") { music.update("keep") }
                }
                Section("Participants") {
                    ForEach(music.playback.members, id: \.id) { member in
                        Text(member.name + (member.isHost == true ? " · Hôte" : ""))
                    }
                }
                if music.playback.blind != nil {
                    NavigationLink("Partie en cours") { SharedRound() }
                } else if !music.invite.isEmpty && music.playback.shared {
                    NavigationLink("Lancer un Blind Test") { BlindSetup(songs: music.mix) }
                }
                Button("Quitter", role: .destructive) { music.update("leave"); music.invite = "" }
            } else {
                Button("Créer une session") { Task { music.invite = await music.read("host") ?? "" } }
                Section("Rejoindre une session") {
                    TextField("Lien d’invitation", text: $uri).textInputAutocapitalization(.never).autocorrectionDisabled()
                    Button("Rejoindre") { music.update("join", ["arg": uri]) }.disabled(uri.isEmpty)
                    Text("Tu peux aussi scanner le QR code avec l’app Appareil photo.").font(.footnote)
                }
            }
        }.navigationTitle("Ensemble")
    }
}
