import SwiftUI

struct CreateGame: View {
  @ObservedObject var gameSession: MultipeerConnector
  var body: some View {
    ScrollView {
      VStack(spacing: 20) {
        Text("Game Lobby").font(.largeTitle.bold())
        Text("Host: \(gameSession.playerName)")
        Text(gameSession.connectionStatus).font(.footnote).foregroundStyle(.secondary)
        Text(
          "Use the same Wi-Fi network or hotspot on every device. iOS and Android players can join together."
        )
        .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
        if !gameSession.hostAddresses.isEmpty {
          VStack(spacing: 4) {
            Text("Manual join address").font(.caption)
            ForEach(gameSession.hostAddresses, id: \.self) {
              Text($0).font(.callout.monospaced()).textSelection(.enabled)
            }
          }.padding().background(.thinMaterial, in: RoundedRectangle(cornerRadius: 12))
        }
        Text("Players joined: \(gameSession.connectedPeers.count) / 4")
        if gameSession.connectedPeers.isEmpty {
          Text("Waiting for players to join…").foregroundStyle(.secondary)
        }
        ForEach(gameSession.connectedPeers) { peer in
          HStack {
            Text(peer.name)
            Spacer()
            Menu("Player \(peer.playerIndex + 1)") {
              ForEach((gameSession.availableSeatIndices + [peer.playerIndex]).sorted(), id: \.self)
              { seat in
                Button("Player \(seat + 1)") { gameSession.assign(peer, to: seat) }
              }
            }
          }.padding().background(.thinMaterial, in: RoundedRectangle(cornerRadius: 12))
        }
        Button("Start Game") { gameSession.startGame() }
          .buttonStyle(.borderedProminent).disabled(!gameSession.canStartGame)
      }.padding().frame(maxWidth: 640)
        .frame(maxWidth: .infinity)
    }
  }
}
