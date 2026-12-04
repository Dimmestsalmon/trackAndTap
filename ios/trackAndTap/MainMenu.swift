import SwiftUI

struct MainMenu: View {
  @StateObject private var gameSession = MultipeerConnector()

  var body: some View {
    NavigationStack {
      Group {
        switch gameSession.role {
        case .none:
          VStack(spacing: 24) {
            Text("Track & Tap").font(.largeTitle.bold())
            Text("Four players. One shared life tracker.").foregroundStyle(.secondary)
            TextField("Your name", text: $gameSession.playerName)
              .textFieldStyle(.roundedBorder).frame(maxWidth: 320)
            Button("Create Game") { gameSession.startAdvertising() }.buttonStyle(.borderedProminent)
            Button("Join Game") { gameSession.startBrowsing() }.buttonStyle(.bordered)
            Text(gameSession.connectionStatus).font(.footnote).foregroundStyle(.secondary)
            Text("Connect iOS and Android devices to the same Wi-Fi network or hotspot.")
              .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
          }.padding()
        case .host:
          if gameSession.gameHasStarted {
            MainGameView(gameSession: gameSession)
          } else {
            CreateGame(gameSession: gameSession)
          }
        case .guest:
          if gameSession.gameHasStarted, let seat = gameSession.assignedPlayerIndex {
            PlayerView(gameSession: gameSession, playerIndex: seat)
          } else {
            JoinGame(gameSession: gameSession)
          }
        }
      }
      .toolbar {
        if gameSession.role != .none {
          ToolbarItem(placement: .cancellationAction) {
            Button(gameSession.role == .host ? "End Session" : "Leave Game", role: .destructive) {
              gameSession.leaveSession()
            }
          }
        }
        if gameSession.role == .host && gameSession.gameHasStarted {
          ToolbarItem(placement: .primaryAction) { Button("New Game") { gameSession.resetGame() } }
        }
      }
    }
  }
}
struct MainMenu_Previews: PreviewProvider {
  static var previews: some View { MainMenu() }
}
