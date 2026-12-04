import SwiftUI

struct JoinGame: View {
  @ObservedObject var gameSession: MultipeerConnector
  @State private var address = ""
  var body: some View {
    ScrollView {
      VStack(spacing: 20) {
        Text("Available Games").font(.largeTitle.bold())
        Text(gameSession.connectionStatus).foregroundStyle(.secondary).multilineTextAlignment(
          .center)
        if gameSession.isConnecting { ProgressView() }
        if let seat = gameSession.assignedPlayerIndex {
          Label("You are Player \(seat + 1)", systemImage: "person.fill")
          Text("Keep this screen open until the host starts the game.").font(.footnote)
            .foregroundStyle(.secondary)
        } else {
          Text(
            "Connect to the same Wi-Fi network or hotspot as the host. Allow Local Network access when asked."
          )
          .font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
          ForEach(gameSession.foundPeers) { game in
            Button(game.name) { gameSession.join(game) }.buttonStyle(.bordered)
          }
          if gameSession.foundPeers.isEmpty {
            Text("Searching for hosts…").font(.footnote).foregroundStyle(.secondary)
          }
          Divider()
          Text("Join by address").font(.headline)
          TextField("192.168.1.10:47652", text: $address)
            .textFieldStyle(.roundedBorder).autocorrectionDisabled()
          Button("Connect") { gameSession.join(address: address) }
            .buttonStyle(.borderedProminent).disabled(
              address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        }
      }.padding().frame(maxWidth: 540).frame(maxWidth: .infinity)
        .disabled(gameSession.isConnecting)
    }
  }
}
