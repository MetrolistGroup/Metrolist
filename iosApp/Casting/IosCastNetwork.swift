import Foundation
import Network
import Security
import Shared

// Protocol framing and playback state live in shared Kotlin. This host only owns Apple networking.
final class IosCastNetworkHost: NSObject, IosCastNetworkProvider {
    func open(host: String, port: Int32, tls: Bool, connectTimeoutMs: Int32, readTimeoutMs: Int32) -> (any IosCastConnection)? {
        guard isCastAddress(host), let port = NWEndpoint.Port(rawValue: UInt16(exactly: port) ?? 0), port.rawValue > 0 else { return nil }
        let certificate = CastPeerCertificate()
        let parameters: NWParameters
        if tls {
            let options = NWProtocolTLS.Options()
            sec_protocol_options_set_tls_resumption_enabled(options.securityProtocolOptions, false)
            // DeviceAuth verifies this live channel certificate before any Cast application messages.
            sec_protocol_options_set_verify_block(options.securityProtocolOptions, { _, trust, complete in
                let peerTrust = sec_trust_copy_ref(trust).takeRetainedValue()
                guard let peer = SecTrustGetCertificateAtIndex(peerTrust, 0) else { complete(false); return }
                complete(certificate.capture(SecCertificateCopyData(peer) as Data))
            }, .global())
            parameters = NWParameters(tls: options, tcp: NWProtocolTCP.Options())
        } else {
            parameters = .tcp
        }
        parameters.requiredInterfaceType = .wifi
        let socket = CastConnection(NWConnection(host: NWEndpoint.Host(host), port: port, using: parameters), timeout: Double(readTimeoutMs) / 1000, certificate: tls ? certificate : nil)
        return socket.start(timeout: Double(connectTimeoutMs) / 1000) ? socket : nil
    }

    func localAddress(host: String) -> String? {
        guard isCastAddress(host) else { return nil }
        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { return nil }
        defer { Darwin.close(fd) }
        var target = sockaddr_in()
        target.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        target.sin_family = sa_family_t(AF_INET)
        target.sin_port = UInt16(9).bigEndian
        guard inet_pton(AF_INET, host, &target.sin_addr) == 1 else { return nil }
        let connected = withUnsafePointer(to: &target) { $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { Darwin.connect(fd, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) } }
        guard connected == 0 else { return nil }
        var local = sockaddr_in()
        var size = socklen_t(MemoryLayout<sockaddr_in>.size)
        let result = withUnsafeMutablePointer(to: &local) { $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { getsockname(fd, $0, &size) } }
        guard result == 0 else { return nil }
        return numericCastHost(&local)
    }

    func listen(port: Int32, onClient: @escaping (any IosCastConnection, String) -> Void,
                onReady: @escaping (KotlinInt) -> Void, onError: @escaping () -> Void) -> (any IosCastHandle)? {
        let requestedPort: NWEndpoint.Port
        if port == 0 {
            requestedPort = .any
        } else {
            guard let value = UInt16(exactly: port), let valid = NWEndpoint.Port(rawValue: value) else { return nil }
            requestedPort = valid
        }
        do {
            let parameters = NWParameters.tcp
            parameters.allowLocalEndpointReuse = true
            parameters.requiredInterfaceType = .wifi
            (parameters.defaultProtocolStack.internetProtocol as? NWProtocolIP.Options)?.version = .v4
            let listener = try NWListener(using: parameters, on: requestedPort)
            listener.stateUpdateHandler = { state in
                if case .ready = state, let actual = listener.port { _ = onReady(KotlinInt(int: Int32(actual.rawValue))) }
                if case .failed = state { _ = onError() }
            }
            listener.newConnectionHandler = { connection in
                guard case let .hostPort(host, _) = connection.endpoint,
                      case let .ipv4(address) = host else { connection.cancel(); return }
                let peer = address.rawValue.map { String($0) }.joined(separator: ".")
                guard isCastAddress(peer) else { connection.cancel(); return }
                let socket = CastConnection(connection, timeout: 30)
                // Starting blocks only this worker while Network.framework delivers callbacks on its own queue.
                DispatchQueue.global(qos: .userInitiated).async {
                    guard socket.start(timeout: 8) else { return }
                    _ = onClient(socket, peer)
                }
            }
            listener.start(queue: .global(qos: .userInitiated))
            return CastListener(listener)
        } catch { _ = onError(); return nil }
    }

    func discover(onFound: @escaping (String, String, String, KotlinInt, String) -> Void,
                  onLost: @escaping (String) -> Void, onError: @escaping () -> Void) -> any IosCastHandle {
        let discovery = CastDiscovery(found: onFound, lost: onLost, error: onError)
        DispatchQueue.main.async { discovery.start() }
        return discovery
    }
}

private func isCastAddress(_ host: String) -> Bool {
    let text = host.components(separatedBy: ".")
    let parts = text.compactMap { Int($0) }
    guard parts.count == 4, zip(text, parts).allSatisfy({ $0.0 == String($0.1) }), parts.allSatisfy({ (0...255).contains($0) }) else { return false }
    return parts[0] == 10 || parts[0] == 172 && (16...31).contains(parts[1]) ||
        parts[0] == 192 && parts[1] == 168 || parts[0] == 169 && parts[1] == 254
}

private func numericCastHost(_ address: UnsafeMutablePointer<sockaddr_in>) -> String? {
    let size = socklen_t(INET_ADDRSTRLEN)
    var buffer = [CChar](repeating: 0, count: Int(size))
    guard inet_ntop(AF_INET, &address.pointee.sin_addr, &buffer, size) != nil else { return nil }
    return String(cString: buffer)
}

private final class CastListener: NSObject, IosCastHandle {
    let listener: NWListener
    init(_ listener: NWListener) { self.listener = listener }
    func close() { listener.stateUpdateHandler = nil; listener.newConnectionHandler = nil; listener.cancel() }
}

private final class CastPeerCertificate: @unchecked Sendable {
    private let lock = NSLock()
    private var certificate: Data?

    func capture(_ value: Data) -> Bool {
        lock.lock(); defer { lock.unlock() }
        guard !value.isEmpty, value.count <= 16 * 1024, certificate == nil || certificate == value else { return false }
        certificate = value
        return true
    }

    func read() -> Data? { lock.lock(); defer { lock.unlock() }; return certificate }
}

private final class CastConnection: NSObject, IosCastConnection, @unchecked Sendable {
    let connection: NWConnection
    let condition = NSCondition()
    let timeout: TimeInterval
    private var buffer = Data()
    private var receiveEnded = false
    private var ended = false
    private var failed = false
    private var deadline: Date?
    private let certificate: CastPeerCertificate?
    private let queue = DispatchQueue(label: "com.metrolist.cast.socket")

    private final class SendResult: @unchecked Sendable {
        let completion = DispatchSemaphore(value: 0)
        var succeeded = false
    }

    init(_ connection: NWConnection, timeout: TimeInterval, certificate: CastPeerCertificate? = nil) {
        self.connection = connection; self.timeout = timeout; self.certificate = certificate
    }

    func peerCertificate() -> Data? { certificate?.read() }

    func setDeadline(timeoutMs: Int32) {
        condition.lock()
        deadline = timeoutMs > 0 ? Date(timeIntervalSinceNow: Double(timeoutMs) / 1000) : nil
        condition.broadcast(); condition.unlock()
    }

    func start(timeout: TimeInterval) -> Bool {
        let ready = DispatchSemaphore(value: 0)
        connection.stateUpdateHandler = { [weak self] state in
            guard let self else { return }
            switch state {
            case .ready: ready.signal()
            case .failed, .cancelled: self.finish(failed: true); ready.signal()
            default: break
            }
        }
        connection.start(queue: queue)
        guard ready.wait(timeout: .now() + timeout) == .success else { close(); return false }
        condition.lock(); let connected = !ended; condition.unlock()
        if connected { receive() } else { close() }
        return connected
    }

    private func receive() {
        connection.receive(minimumIncompleteLength: 1, maximumLength: 64 * 1024) { [weak self] data, _, complete, error in
            guard let self else { return }
            self.condition.lock()
            guard !self.ended else { self.condition.unlock(); return }
            if let data { self.buffer.append(data) }
            let overflow = self.buffer.count > 1024 * 1024
            if complete { self.receiveEnded = true }
            if error != nil || overflow { self.ended = true; self.failed = true }
            let again = !self.receiveEnded && !self.ended
            self.condition.broadcast(); self.condition.unlock()
            if overflow { self.connection.cancel() }
            if again { self.receive() }
        }
    }

    func read(count: Int32) -> Data? {
        guard count > 0 else { return Data() }
        condition.lock(); defer { condition.unlock() }
        let deadline = min(self.deadline ?? .distantFuture, Date(timeIntervalSinceNow: timeout))
        guard deadline > Date() else { return nil }
        while buffer.isEmpty && !receiveEnded && !ended {
            guard condition.wait(until: deadline) else { return nil }
        }
        if failed { return nil }
        let data = Data(buffer.prefix(Int(count)))
        buffer.removeFirst(data.count)
        return data
    }

    func write(data: Data) -> Bool {
        let result = SendResult()
        condition.lock()
        let closed = ended
        let waitTimeout = min(timeout, deadline?.timeIntervalSinceNow ?? timeout)
        condition.unlock()
        guard !closed, waitTimeout > 0 else { return false }
        connection.send(content: data, completion: .contentProcessed { [weak self] error in
            if error != nil { self?.finish(failed: true) }
            result.succeeded = error == nil
            result.completion.signal()
        })
        guard result.completion.wait(timeout: .now() + waitTimeout) == .success else { close(); return false }
        return result.succeeded
    }

    private func finish(failed: Bool) { condition.lock(); ended = true; self.failed = self.failed || failed; condition.broadcast(); condition.unlock() }
    func close() { finish(failed: false); connection.cancel() }
}

private final class CastDiscovery: NSObject, IosCastHandle, NetServiceBrowserDelegate, NetServiceDelegate, @unchecked Sendable {
    let found: (String, String, String, KotlinInt, String) -> Void
    let lost: (String) -> Void
    let error: () -> Void
    private var browsers = [NetServiceBrowser]()
    private var services = [String: NetService]()
    private var stopped = false
    private var ssdp: DispatchSourceRead?
    private var ssdpTimer: DispatchSourceTimer?
    private var ssdpFailed = false

    init(found: @escaping (String, String, String, KotlinInt, String) -> Void, lost: @escaping (String) -> Void, error: @escaping () -> Void) {
        self.found = found; self.lost = lost; self.error = error
    }
    func start() {
        guard !stopped else { return }
        for type in ["_googlecast._tcp.", "_fcast._tcp.", "_sonos._tcp.", "_sendspin._tcp.", "_sendspin-server._tcp."] {
            let browser = NetServiceBrowser(); browser.delegate = self; browsers.append(browser)
            browser.searchForServices(ofType: type, inDomain: "local.")
        }
        startSsdp()
    }
    private func key(_ service: NetService) -> String { service.type + service.name }
    func netServiceBrowser(_ browser: NetServiceBrowser, didFind service: NetService, moreComing: Bool) {
        guard !stopped else { return }
        let id = key(service)
        guard services[id] !== service, services[id] != nil || services.count < 128 else { return }
        removeService(id)
        services[id] = service; service.delegate = self; service.resolve(withTimeout: 8)
    }
    func netServiceBrowser(_ browser: NetServiceBrowser, didRemove service: NetService, moreComing: Bool) {
        removeService(key(service))
    }
    private func removeService(_ id: String) {
        guard let service = services.removeValue(forKey: id) else { return }
        service.delegate = nil
        service.stop()
        _ = lost(id)
    }
    func netServiceBrowser(_ browser: NetServiceBrowser, didNotSearch errorDict: [String: NSNumber]) { _ = error() }
    func netService(_ sender: NetService, didNotResolve errorDict: [String: NSNumber]) {
        let id = key(sender)
        guard !stopped, services[id] === sender else { return }
        removeService(id)
    }
    func netServiceDidResolveAddress(_ sender: NetService) {
        let id = key(sender)
        guard !stopped, services[id] === sender else { return }
        guard (1...65535).contains(sender.port) else { return }
        let hosts = sender.addresses?.compactMap { data -> String? in
            data.withUnsafeBytes { bytes in
                guard let address = bytes.baseAddress, bytes.count >= MemoryLayout<sockaddr_in>.size,
                      address.assumingMemoryBound(to: sockaddr.self).pointee.sa_family == AF_INET else { return nil }
                var value = address.assumingMemoryBound(to: sockaddr_in.self).pointee
                return numericCastHost(&value)
            }
        }.filter(isCastAddress).sorted { left, right in
            let leftLinkLocal = left.hasPrefix("169.254.")
            let rightLinkLocal = right.hasPrefix("169.254.")
            return leftLinkLocal != rightLinkLocal && !leftLinkLocal
        } ?? []
        guard var host = hosts.first else { return }
        let txt = sender.txtRecordData().map(NetService.dictionary(fromTXTRecord:)) ?? [:]
        let isSendspin = sender.type.hasPrefix("_sendspin")
        let name = txt[isSendspin ? "name" : "fn"].flatMap { String(data: $0, encoding: .utf8) }.flatMap { $0.isEmpty ? nil : $0 } ?? sender.name
        var typeOrLocation = sender.type
        if sender.type.hasPrefix("_sonos") {
            guard let location = txt["location"].flatMap({ String(data: $0, encoding: .utf8) }),
                  let endpoint = URL(string: location), endpoint.scheme == "http",
                  let locationHost = endpoint.host, hosts.contains(locationHost), endpoint.user == nil, endpoint.password == nil,
                  (1...65535).contains(endpoint.port ?? 80) else { return }
            host = locationHost
            typeOrLocation = location
        }
        if isSendspin {
            // The Kotlin side checks the path before it connects.
            guard let path = txt["path"].flatMap({ String(data: $0, encoding: .utf8) }) else { return }
            typeOrLocation = sender.type + " " + path
        }
        _ = found(id, name, host, KotlinInt(int: Int32(sender.port)), typeOrLocation)
    }
    private func startSsdp() {
        let fd = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { stopFailedSsdp(); return }
        fcntl(fd, F_SETFL, O_NONBLOCK)
        let source = DispatchSource.makeReadSource(fileDescriptor: fd, queue: .main)
        source.setCancelHandler { Darwin.close(fd) }
        source.setEventHandler { [weak self] in
            guard let self, !self.stopped, !self.ssdpFailed else { return }
            let capacity = 8192
            var bytes = [UInt8](repeating: 0, count: capacity)
            let count = recv(fd, &bytes, capacity, 0)
            guard count > 0 else { return }
            let response = String(decoding: bytes.prefix(count), as: UTF8.self)
            guard response.hasPrefix("HTTP/1.1 200"), let line = response.components(separatedBy: "\r\n").first(where: { $0.lowercased().hasPrefix("location:") }),
                  let url = URL(string: String(line.dropFirst(9)).trimmingCharacters(in: .whitespaces)), url.scheme == "http",
                  let host = url.host, isCastAddress(host), url.user == nil, url.password == nil else { return }
            let port = url.port ?? 80
            guard (1...65535).contains(port) else { return }
            _ = self.found("ssdp:" + url.absoluteString, "", host, KotlinInt(int: Int32(port)), url.absoluteString)
        }
        source.resume(); ssdp = source
        let timer = DispatchSource.makeTimerSource(queue: .main)
        timer.setEventHandler { [weak self] in
            guard let self, !self.stopped, !self.ssdpFailed else { return }
            var target = sockaddr_in()
            target.sin_len = UInt8(MemoryLayout<sockaddr_in>.size); target.sin_family = sa_family_t(AF_INET)
            target.sin_port = UInt16(1900).bigEndian
            inet_pton(AF_INET, "239.255.255.250", &target.sin_addr)
            for type in ["urn:schemas-upnp-org:device:MediaRenderer:1", "urn:schemas-upnp-org:device:ZonePlayer:1"] {
                let data = Data("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: \(type)\r\n\r\n".utf8)
                let result = data.withUnsafeBytes { bytes in withUnsafePointer(to: &target) { $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sendto(fd, bytes.baseAddress, bytes.count, 0, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) } } }
                if result < 0 { self.stopFailedSsdp(); return }
            }
        }
        timer.schedule(deadline: .now(), repeating: .seconds(15)); timer.resume(); ssdpTimer = timer
    }
    private func stopFailedSsdp() {
        guard !ssdpFailed else { return }
        ssdpFailed = true
        ssdpTimer?.cancel(); ssdpTimer = nil
        ssdp?.cancel(); ssdp = nil
        // Bonjour and manual renderer URLs remain usable without multicast permission.
    }
    func close() {
        DispatchQueue.main.async {
            self.stopped = true
            self.browsers.forEach { $0.stop(); $0.delegate = nil }; self.browsers.removeAll()
            self.services.values.forEach { $0.stop(); $0.delegate = nil }; self.services.removeAll()
            self.ssdpTimer?.cancel(); self.ssdpTimer = nil; self.ssdp?.cancel(); self.ssdp = nil
        }
    }
}
