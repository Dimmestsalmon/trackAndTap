import Foundation

#if canImport(Darwin)
  import Darwin
#endif

extension MultipeerConnector {
  /// Display usable IPv4 LAN addresses for devices whose multicast discovery is unavailable.
  static func localAddresses() -> [String] {
    var pointer: UnsafeMutablePointer<ifaddrs>?
    guard getifaddrs(&pointer) == 0, let first = pointer else { return [] }
    defer { freeifaddrs(pointer) }
    var addresses: [String] = []
    var cursor: UnsafeMutablePointer<ifaddrs>? = first
    while let item = cursor {
      defer { cursor = item.pointee.ifa_next }
      guard let address = item.pointee.ifa_addr,
        address.pointee.sa_family == UInt8(AF_INET),
        item.pointee.ifa_flags & UInt32(IFF_UP) != 0,
        item.pointee.ifa_flags & UInt32(IFF_LOOPBACK) == 0
      else { continue }
      var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
      if getnameinfo(
        address, socklen_t(address.pointee.sa_len), &host, socklen_t(host.count), nil, 0,
        NI_NUMERICHOST) == 0
      {
        addresses.append(String(cString: host))
      }
    }
    return Array(Set(addresses)).sorted()
  }
}
