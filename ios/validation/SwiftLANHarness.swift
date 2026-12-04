import Darwin
import Foundation

/// Drives the actual app connector for reproducible Swift/Kotlin TCP interoperability tests.
@main
struct SwiftLANHarness {
  @MainActor static func main() async {
    let args = CommandLine.arguments
    func option(_ name: String, fallback: String) -> String {
      guard let index = args.firstIndex(of: name), index + 1 < args.count else { return fallback }
      return args[index + 1]
    }
    let mode = args.dropFirst().first ?? "host"
    let seconds = Double(option("--seconds", fallback: "30")) ?? 30
    let players = Int(option("--players", fallback: "1")) ?? 1
    let delta = Int(option("--delta", fallback: "-1")) ?? -1
    let session = MultipeerConnector()
    session.playerName = option("--name", fallback: "Swift Harness")
    if mode == "host" {
      session.startAdvertising()
    } else if mode == "guest" {
      session.startBrowsing()
      session.join(address: option("--address", fallback: "127.0.0.1:47652"))
    } else {
      print(
        "usage: SwiftLANHarness host|guest [--seconds 30] [--players 1] [--address 127.0.0.1:47652] [--delta -1]"
      )
      exit(2)
    }
    let until = ProcessInfo.processInfo.systemUptime + seconds
    var previous = ""
    var requested = false
    var expected: Int?
    var confirmed = false
    while ProcessInfo.processInfo.systemUptime < until {
      if mode == "host", session.connectedPeers.count >= players, !session.gameHasStarted {
        session.startGame()
      }
      if mode == "guest", session.gameHasStarted, let seat = session.assignedPlayerIndex {
        if !requested {
          requested = true
          expected = session.gameState.totals[seat] + delta
          session.requestLifeChange(index: seat, delta: delta)
        } else if session.gameState.totals[seat] == expected {
          confirmed = true
        }
      }
      let state =
        "STATE role=\(session.role) revision=\(session.gameState.revision) started=\(session.gameHasStarted) totals=\(session.gameState.totals) peers=\(session.connectedPeers.count) seat=\(session.assignedPlayerIndex.map(String.init) ?? "none") status=\(session.connectionStatus)"
      if state != previous {
        print(state)
        fflush(stdout)
        previous = state
      }
      try? await Task.sleep(for: .milliseconds(50))
    }
    session.leaveSession()
    if mode == "guest" {
      print(
        confirmed
          ? "PASS Swift guest life change confirmed by host"
          : "FAIL Swift guest did not observe its approved change")
      exit(confirmed ? 0 : 1)
    }
  }
}
