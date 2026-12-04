import Foundation

/// Version 1: UTF-8 JSON objects separated by LF. Shared with the Kotlin app.
struct LANPeer: Codable, Equatable, Hashable, Identifiable {
  var id: String
  var name: String
  var playerIndex: Int
  var displayName: String { name }
}

struct GameSnapshot: Codable, Equatable {
  var sessionId: String
  var revision: Int
  var totals: [Int]
  var started: Bool
  var peers: [LANPeer]

  var isValid: Bool {
    !sessionId.isEmpty && sessionId.utf16.count <= 128 && revision >= 0
      && revision <= Int(Int32.max)
      && totals.count == 4 && totals.allSatisfy { Int32(exactly: $0) != nil } && peers.count <= 4
      && Set(peers.map(\.id)).count == peers.count
      && Set(peers.map(\.playerIndex)).count == peers.count
      && peers.allSatisfy {
        !$0.id.isEmpty && $0.id.utf16.count <= 128 && !$0.name.isEmpty && $0.name.utf16.count <= 64
          && (0..<4).contains($0.playerIndex)
      }
  }
}

struct WireMessage: Codable {
  var version: Int = 1
  var type: String
  var clientId: String?
  var name: String?
  var requestId: String?
  var playerIndex: Int?
  var delta: Int?
  var snapshot: GameSnapshot?
  var code: String?
  var message: String?
}

enum GameWire {
  static let port: UInt16 = 47652
  static let maximumLineBytes = 16_384
  static let serviceType = "_tracktap._tcp"

  static func encode(_ message: WireMessage) throws -> Data {
    var data = try JSONEncoder().encode(message)
    guard data.count <= maximumLineBytes else { throw ProtocolError.frameTooLarge }
    data.append(10)
    return data
  }

  static func decode(_ line: Data) throws -> WireMessage {
    guard line.count <= maximumLineBytes else { throw ProtocolError.frameTooLarge }
    let message = try JSONDecoder().decode(WireMessage.self, from: line)
    guard message.version == 1 else { throw ProtocolError.unsupportedVersion }
    return message
  }

  enum ProtocolError: Error { case frameTooLarge, unsupportedVersion }
}
