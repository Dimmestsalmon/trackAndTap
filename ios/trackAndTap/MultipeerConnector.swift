import Combine
import Foundation
import Network

#if os(iOS) || os(visionOS)
  import UIKit
#endif

struct DiscoveredGame: Identifiable, Hashable {
  var id: String
  var name: String
  var endpoint: NWEndpoint
  var displayName: String { name }
}

/// A host-authoritative LAN session. All transport callbacks and mutations run on main.
/// The name is retained so existing SwiftUI integrations continue to work.
@MainActor
final class MultipeerConnector: ObservableObject {
  enum SessionRole { case none, host, guest }
  @Published private(set) var foundPeers: [DiscoveredGame] = []
  @Published private(set) var connectedPeers: [LANPeer] = []
  @Published private(set) var connectionStatus = "Not connected"
  @Published private(set) var gameHasStarted = false
  @Published private(set) var gameState = GameState()
  @Published private(set) var role: SessionRole = .none
  @Published private(set) var assignedPlayerIndex: Int?
  @Published private(set) var isConnecting = false
  @Published var playerName: String
  @Published private(set) var hostAddresses: [String] = []

  private let clientId = UUID().uuidString
  private var sessionId = UUID().uuidString
  private var remoteSessionId: String?
  private var listener: NWListener?
  private var browser: NWBrowser?
  private var guestConnection: NWConnection?
  private var guestBuffer = Data()
  private var heartbeatTimer: Timer?
  private var guestLastReceived = ProcessInfo.processInfo.systemUptime
  private var connections: [UUID: ClientConnection] = [:]
  private struct RequestKey: Hashable {
    let clientId: String
    let requestId: String
  }
  private var processedRequests = Set<RequestKey>()
  private var requestOrder: [RequestKey] = []

  private final class ClientConnection: @unchecked Sendable {
    let connection: NWConnection
    var buffer = Data()
    var peer: LANPeer?
    var lastReceived = ProcessInfo.processInfo.systemUptime
    init(_ connection: NWConnection) { self.connection = connection }
  }

  init() {
    #if os(iOS) || os(visionOS)
      playerName = String(UIDevice.current.name.prefix(64))
    #else
      playerName = String((Host.current().localizedName ?? "Player").prefix(64))
    #endif
  }

  private var localName: String {
    let name = playerName.trimmingCharacters(in: .whitespacesAndNewlines)
    var result = name.isEmpty ? "Player" : name
    while result.utf16.count > 64 { result.removeLast() }
    return result
  }

  var canStartGame: Bool { role == .host && !connectedPeers.isEmpty && !gameHasStarted }
  var availableSeatIndices: [Int] {
    (0..<4).filter { index in !connectedPeers.contains { $0.playerIndex == index } }
  }

  func startAdvertising() {
    leaveSession()
    role = .host
    sessionId = UUID().uuidString
    connectionStatus = "Starting host…"
    do {
      let parameters = NWParameters.tcp
      parameters.includePeerToPeer = true
      let listener = try NWListener(
        using: parameters, on: NWEndpoint.Port(rawValue: GameWire.port)!)
      self.listener = listener
      var serviceName = "Track & Tap - \(localName)"
      while serviceName.utf8.count > 63 { serviceName.removeLast() }
      listener.service = NWListener.Service(name: serviceName, type: GameWire.serviceType)
      listener.stateUpdateHandler = { [weak self, weak listener] state in
        MainActor.assumeIsolated {
          guard let self, self.listener === listener else { return }
          switch state {
          case .ready:
            self.connectionStatus = "Hosting on port \(GameWire.port)"
            self.hostAddresses = Self.localAddresses().map { "\($0):\(GameWire.port)" }
          case .failed(let error):
            self.leaveSession()
            self.connectionStatus = "Could not host: \(error.localizedDescription)"
          default: break
          }
        }
      }
      listener.newConnectionHandler = { [weak self, weak listener] connection in
        MainActor.assumeIsolated {
          guard let self, self.listener === listener else {
            connection.cancel()
            return
          }
          self.accept(connection)
        }
      }
      listener.start(queue: .main)
      startHeartbeat()
    } catch {
      leaveSession()
      connectionStatus = "Could not host: \(error.localizedDescription)"
    }
  }

  func startBrowsing() {
    leaveSession()
    role = .guest
    connectionStatus = "Looking for games on your local network…"
    let parameters = NWParameters.tcp
    parameters.includePeerToPeer = true
    let browser = NWBrowser(
      for: .bonjour(type: GameWire.serviceType, domain: nil), using: parameters)
    self.browser = browser
    browser.browseResultsChangedHandler = { [weak self, weak browser] results, _ in
      MainActor.assumeIsolated {
        guard let self, self.browser === browser else { return }
        self.foundPeers = results.compactMap { result in
          guard case .service(let name, _, _, _) = result.endpoint else { return nil }
          return DiscoveredGame(
            id: String(describing: result.endpoint), name: name, endpoint: result.endpoint)
        }.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
      }
    }
    browser.stateUpdateHandler = { [weak self, weak browser] state in
      MainActor.assumeIsolated {
        guard let self, self.browser === browser else { return }
        if case .failed(let error) = state {
          self.connectionStatus =
            "Discovery unavailable: \(error.localizedDescription). Enter the host address below."
        }
      }
    }
    browser.start(queue: .main)
  }

  func join(_ game: DiscoveredGame) { connect(to: game.endpoint) }

  func join(address: String) {
    let value = address.trimmingCharacters(in: .whitespacesAndNewlines)
    var host = value
    var port = GameWire.port
    if value.hasPrefix("["), let end = value.firstIndex(of: "]") {
      host = String(value[value.index(after: value.startIndex)..<end])
      let suffix = value[value.index(after: end)...]
      if !suffix.isEmpty {
        guard suffix.first == ":", let parsed = UInt16(suffix.dropFirst()), parsed > 0 else {
          connectionStatus = "Enter a host address and valid port."
          return
        }
        port = parsed
      }
    } else if value.filter({ $0 == ":" }).count == 1, let colon = value.lastIndex(of: ":") {
      host = String(value[..<colon])
      guard let parsed = UInt16(value[value.index(after: colon)...]), parsed > 0 else {
        connectionStatus = "Enter a valid port between 1 and 65535."
        return
      }
      port = parsed
    }
    guard !host.isEmpty, !host.contains("/"), !host.contains(" ") else {
      connectionStatus = "Enter the host IP address, for example 192.168.1.10:47652."
      return
    }
    connect(to: .hostPort(host: NWEndpoint.Host(host), port: NWEndpoint.Port(rawValue: port)!))
  }

  private func connect(to endpoint: NWEndpoint) {
    guard role == .guest, guestConnection == nil else { return }
    isConnecting = true
    connectionStatus = "Connecting…"
    guestBuffer.removeAll()
    remoteSessionId = nil
    let connection = NWConnection(to: endpoint, using: .tcp)
    guestConnection = connection
    guestLastReceived = ProcessInfo.processInfo.systemUptime
    startHeartbeat()
    connection.stateUpdateHandler = { [weak self, weak connection] state in
      MainActor.assumeIsolated {
        guard let self, let connection, self.guestConnection === connection else { return }
        switch state {
        case .ready:
          self.send(
            WireMessage(type: "hello", clientId: self.clientId, name: self.localName),
            on: connection)
          self.receiveGuest(connection)
        case .failed(let error):
          self.disconnectGuest("Connection failed: \(error.localizedDescription)")
        case .waiting(let error):
          self.connectionStatus = "Waiting for network: \(error.localizedDescription)"
        case .cancelled: self.disconnectGuest("Disconnected from host")
        default: break
        }
      }
    }
    connection.start(queue: .main)
    DispatchQueue.main.asyncAfter(deadline: .now() + 10) { [weak self, weak connection] in
      guard let self, let connection, self.guestConnection === connection,
        self.remoteSessionId == nil
      else { return }
      self.disconnectGuest("The host did not respond. Check the address and local network access.")
    }
  }

  private func accept(_ connection: NWConnection) {
    guard role == .host, connections.count < 12 else {
      connection.cancel()
      return
    }
    let id = UUID()
    let client = ClientConnection(connection)
    connections[id] = client
    connection.stateUpdateHandler = { [weak self, weak connection] state in
      MainActor.assumeIsolated {
        guard let self, let connection, self.connections[id]?.connection === connection else {
          return
        }
        switch state {
        case .ready: self.receiveHost(id)
        case .failed, .cancelled: self.removeClient(id)
        default: break
        }
      }
    }
    connection.start(queue: .main)
    DispatchQueue.main.asyncAfter(deadline: .now() + 10) { [weak self] in
      guard let self, let client = self.connections[id], client.peer == nil else { return }
      self.reject(id, code: "handshake_timeout", message: "Send hello within ten seconds.")
    }
  }

  private func receiveHost(_ id: UUID) {
    guard let client = connections[id] else { return }
    client.connection.receive(minimumIncompleteLength: 1, maximumLength: 8192) {
      [weak self] data, _, complete, error in
      MainActor.assumeIsolated {
        guard let self, let current = self.connections[id], current === client else { return }
        if let data {
          client.lastReceived = ProcessInfo.processInfo.systemUptime
          client.buffer.append(data)
          do {
            while let newline = client.buffer.firstIndex(of: 10) {
              let line = Data(client.buffer[..<newline])
              client.buffer.removeSubrange(...newline)
              self.handleHost(try GameWire.decode(line), id: id)
              if self.connections[id] == nil { return }
            }
            guard client.buffer.count <= GameWire.maximumLineBytes else {
              throw GameWire.ProtocolError.frameTooLarge
            }
          } catch {
            self.reject(
              id, code: "invalid_message",
              message: "Expected a version 1 JSON message, at most 16384 bytes.")
            return
          }
        }
        if complete || error != nil { self.removeClient(id) } else { self.receiveHost(id) }
      }
    }
  }

  private func handleHost(_ message: WireMessage, id: UUID) {
    guard let client = connections[id] else { return }
    if client.peer == nil {
      guard message.type == "hello", let peerId = message.clientId, !peerId.isEmpty,
        peerId.utf16.count <= 128,
        let rawName = message.name
      else {
        reject(id, code: "invalid_hello", message: "A client ID and player name are required.")
        return
      }
      let name = rawName.trimmingCharacters(in: .whitespacesAndNewlines)
      guard !name.isEmpty, name.utf16.count <= 64 else {
        reject(id, code: "invalid_name", message: "Use a player name between 1 and 64 characters.")
        return
      }
      guard !connectedPeers.contains(where: { $0.id == peerId }) else {
        reject(id, code: "duplicate_client", message: "This player is already connected.")
        return
      }
      guard let seat = availableSeatIndices.first else {
        reject(id, code: "full", message: "All four player seats are occupied.")
        return
      }
      client.peer = LANPeer(id: peerId, name: name, playerIndex: seat)
      refreshPeers()
      guard advanceRevision() else { return }
      publishSnapshot()
      return
    }
    if message.type == "ping" {
      send(WireMessage(type: "pong"), on: client.connection)
      return
    }
    if message.type == "pong" { return }
    guard message.type == "change", let requestId = message.requestId, !requestId.isEmpty,
      requestId.utf16.count <= 128,
      let playerIndex = message.playerIndex, let delta = message.delta,
      (-100...100).contains(delta), delta != 0
    else {
      sendError(
        id, code: "invalid_request", message: "Expected a life change between -100 and 100.")
      return
    }
    guard gameHasStarted else {
      sendError(id, code: "not_started", message: "Wait for the host to start the game.")
      return
    }
    guard client.peer?.playerIndex == playerIndex else {
      sendError(
        id, code: "unauthorized", message: "You can only change your assigned player's life.")
      return
    }
    let dedupeKey = RequestKey(clientId: client.peer!.id, requestId: requestId)
    if processedRequests.contains(dedupeKey) {
      publishSnapshot()
      return
    }
    guard applyLifeChange(index: playerIndex, delta: delta) else {
      sendError(
        id, code: "invalid_total", message: "The life total is outside the supported range.")
      return
    }
    processedRequests.insert(dedupeKey)
    requestOrder.append(dedupeKey)
    if requestOrder.count > 2048 { processedRequests.remove(requestOrder.removeFirst()) }
    publishSnapshot()
  }

  private func receiveGuest(_ connection: NWConnection) {
    connection.receive(minimumIncompleteLength: 1, maximumLength: 8192) {
      [weak self, weak connection] data, _, complete, error in
      MainActor.assumeIsolated {
        guard let self, let connection, self.guestConnection === connection else { return }
        if let data {
          self.guestLastReceived = ProcessInfo.processInfo.systemUptime
          self.guestBuffer.append(data)
          do {
            while let newline = self.guestBuffer.firstIndex(of: 10) {
              let line = Data(self.guestBuffer[..<newline])
              self.guestBuffer.removeSubrange(...newline)
              self.handleGuest(try GameWire.decode(line))
              if self.guestConnection == nil { return }
            }
            guard self.guestBuffer.count <= GameWire.maximumLineBytes else {
              throw GameWire.ProtocolError.frameTooLarge
            }
          } catch {
            self.disconnectGuest("The host sent an invalid or unsupported protocol message.")
            return
          }
        }
        if complete || error != nil {
          self.disconnectGuest("The host disconnected. Join a game to reconnect.")
        } else {
          self.receiveGuest(connection)
        }
      }
    }
  }

  private func handleGuest(_ message: WireMessage) {
    if message.type == "error" {
      connectionStatus = message.message ?? "The host rejected the request."
      if remoteSessionId == nil { disconnectGuest(connectionStatus) }
      return
    }
    if message.type == "pong" { return }
    if message.type == "ping", let connection = guestConnection {
      send(WireMessage(type: "pong"), on: connection)
      return
    }
    guard message.type == "snapshot", let snapshot = message.snapshot, snapshot.isValid,
      let seat = message.playerIndex, (0..<4).contains(seat),
      snapshot.peers.contains(where: { $0.id == clientId && $0.playerIndex == seat })
    else {
      disconnectGuest("The host sent an invalid game state.")
      return
    }
    if let previousSession = remoteSessionId {
      guard previousSession == snapshot.sessionId else {
        disconnectGuest("The host changed sessions. Join the new game.")
        return
      }
      guard snapshot.revision >= gameState.revision else { return }
    }
    remoteSessionId = snapshot.sessionId
    gameState.totals = snapshot.totals
    gameState.revision = snapshot.revision
    connectedPeers = snapshot.peers
    assignedPlayerIndex = seat
    gameHasStarted = snapshot.started
    isConnecting = false
    connectionStatus =
      snapshot.started
      ? "Connected — Player \(seat + 1)" : "Connected. Waiting for the host to start…"
  }

  func requestLifeChange(index: Int, delta: Int) {
    guard gameHasStarted, (-100...100).contains(delta), delta != 0 else { return }
    if role == .host {
      if applyLifeChange(index: index, delta: delta) { publishSnapshot() }
    } else if role == .guest, assignedPlayerIndex == index, let connection = guestConnection {
      send(
        WireMessage(type: "change", requestId: UUID().uuidString, playerIndex: index, delta: delta),
        on: connection)
    }
  }

  @discardableResult private func applyLifeChange(index: Int, delta: Int) -> Bool {
    guard gameState.totals.indices.contains(index) else { return false }
    let result = gameState.totals[index].addingReportingOverflow(delta)
    guard !result.overflow, Int32(exactly: result.partialValue) != nil else { return false }
    guard advanceRevision() else { return false }
    gameState.totals[index] = result.partialValue
    return true
  }

  func startGame() {
    guard canStartGame else { return }
    gameHasStarted = true
    guard advanceRevision() else { return }
    publishSnapshot()
  }

  func resetGame() {
    guard role == .host else { return }
    gameState.totals = Array(repeating: 40, count: 4)
    guard advanceRevision() else { return }
    gameHasStarted = false
    publishSnapshot()
  }

  func assign(_ peer: LANPeer, to playerIndex: Int) {
    guard role == .host, !gameHasStarted, (0..<4).contains(playerIndex),
      !connectedPeers.contains(where: { $0.id != peer.id && $0.playerIndex == playerIndex }),
      let client = connections.values.first(where: { $0.peer?.id == peer.id })
    else { return }
    client.peer?.playerIndex = playerIndex
    refreshPeers()
    guard advanceRevision() else { return }
    publishSnapshot()
  }

  func assignedSeat(for peer: LANPeer) -> Int? {
    connectedPeers.first { $0.id == peer.id }?.playerIndex
  }

  private func refreshPeers() {
    connectedPeers = connections.values.compactMap(\.peer).sorted {
      $0.playerIndex < $1.playerIndex
    }
  }

  private func publishSnapshot() {
    let snapshot = GameSnapshot(
      sessionId: sessionId, revision: gameState.revision, totals: gameState.totals,
      started: gameHasStarted, peers: connectedPeers)
    for client in connections.values {
      if let peer = client.peer {
        send(
          WireMessage(type: "snapshot", playerIndex: peer.playerIndex, snapshot: snapshot),
          on: client.connection)
      }
    }
  }

  private func send(_ message: WireMessage, on connection: NWConnection) {
    guard let data = try? GameWire.encode(message) else { return }
    connection.send(
      content: data,
      completion: .contentProcessed { [weak self, weak connection] error in
        MainActor.assumeIsolated {
          guard let self, let connection, error != nil else { return }
          if self.guestConnection === connection {
            self.disconnectGuest("Could not send to the host. Rejoin the game.")
          } else if let id = self.connections.first(where: { $0.value.connection === connection })?
            .key
          {
            self.removeClient(id)
          }
        }
      })
  }

  private func sendError(_ id: UUID, code: String, message: String) {
    guard let client = connections[id] else { return }
    send(WireMessage(type: "error", code: code, message: message), on: client.connection)
  }

  private func reject(_ id: UUID, code: String, message: String) {
    guard let client = connections.removeValue(forKey: id) else { return }
    if let data = try? GameWire.encode(WireMessage(type: "error", code: code, message: message)) {
      client.connection.send(
        content: data, completion: .contentProcessed { _ in client.connection.cancel() })
    } else {
      client.connection.cancel()
    }
    if client.peer != nil {
      refreshPeers()
      guard advanceRevision() else { return }
      publishSnapshot()
    }
  }

  private func removeClient(_ id: UUID) {
    guard let client = connections.removeValue(forKey: id) else { return }
    client.connection.cancel()
    if client.peer != nil {
      refreshPeers()
      guard advanceRevision() else { return }
      publishSnapshot()
    }
  }

  private func advanceRevision() -> Bool {
    guard gameState.revision < Int(Int32.max) else {
      leaveSession()
      connectionStatus = "Session revision limit reached. Create a new game."
      return false
    }
    gameState.revision += 1
    return true
  }

  private func startHeartbeat() {
    heartbeatTimer?.invalidate()
    let timer = Timer(timeInterval: 5, repeats: true) { [weak self] _ in
      MainActor.assumeIsolated {
        guard let self else { return }
        let now = ProcessInfo.processInfo.systemUptime
        if self.role == .host {
          for id in Array(self.connections.keys) {
            guard let client = self.connections[id], client.peer != nil else { continue }
            if now - client.lastReceived > 25 {
              self.removeClient(id)
            } else {
              self.send(WireMessage(type: "ping"), on: client.connection)
            }
          }
        } else if self.role == .guest, let connection = self.guestConnection,
          self.remoteSessionId != nil
        {
          if now - self.guestLastReceived > 25 {
            self.disconnectGuest("The host stopped responding. Rejoin the game.")
          } else {
            self.send(WireMessage(type: "ping"), on: connection)
          }
        }
      }
    }
    heartbeatTimer = timer
    RunLoop.main.add(timer, forMode: .common)
  }

  private func disconnectGuest(_ reason: String) {
    let connection = guestConnection
    guestConnection = nil
    connection?.cancel()
    guestBuffer.removeAll()
    remoteSessionId = nil
    assignedPlayerIndex = nil
    connectedPeers = []
    gameHasStarted = false
    gameState = GameState()
    isConnecting = false
    connectionStatus = reason
  }

  func leaveSession() {
    heartbeatTimer?.invalidate()
    heartbeatTimer = nil
    listener?.cancel()
    listener = nil
    browser?.cancel()
    browser = nil
    let clients = connections.values.map(\.connection)
    connections.removeAll()
    clients.forEach { $0.cancel() }
    disconnectGuest("Not connected")
    foundPeers = []
    hostAddresses = []
    processedRequests.removeAll()
    requestOrder.removeAll()
    role = .none
  }
}
