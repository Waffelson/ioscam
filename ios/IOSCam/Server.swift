import Foundation
import Network

/// TCP-сервер. Один клиент одновременно. Через него же работает и USB:
/// usbmuxd на ПК пробрасывает соединение на этот порт iPhone.
final class StreamServer {
    private var listener: NWListener?
    private var conn: NWConnection?
    private let q = DispatchQueue(label: "net", qos: .userInteractive)
    private var pendingVideo = 0
    private var waitingKey = true
    private var hello = Data()

    private let lock = NSLock()
    private var _hasClient = false
    var hasClient: Bool { lock.lock(); defer { lock.unlock() }; return _hasClient }

    var onClient: ((Bool) -> Void)?
    var onRequestKeyframe: (() -> Void)?

    struct PortError: Error {}

    func start(port: UInt16, hello: Data) throws {
        stop()
        guard let p = NWEndpoint.Port(rawValue: port), port != 0 else { throw PortError() }
        self.hello = hello
        let params = NWParameters.tcp
        if let tcp = params.defaultProtocolStack.transportProtocol as? NWProtocolTCP.Options {
            tcp.noDelay = true
        }
        params.allowLocalEndpointReuse = true
        let l = try NWListener(using: params, on: p)
        l.newConnectionHandler = { [weak self] c in self?.accept(c) }
        l.start(queue: q)
        listener = l
    }

    func stop() {
        q.async {
            self.conn?.cancel(); self.conn = nil
            self.listener?.cancel(); self.listener = nil
            self.setClient(false)
        }
    }

    private func setClient(_ v: Bool) {
        lock.lock(); _hasClient = v; lock.unlock()
        onClient?(v)
    }

    private func accept(_ c: NWConnection) {
        conn?.cancel()
        conn = c
        pendingVideo = 0
        waitingKey = true
        c.stateUpdateHandler = { [weak self, weak c] st in
            guard let self = self, let c = c else { return }
            switch st {
            case .ready:
                let cfg = Packet.make(type: .config, flags: 0, pts: 0, payload: self.hello)
                c.send(content: cfg, completion: .contentProcessed { _ in })
                self.setClient(true)
                self.onRequestKeyframe?()
                self.readLoop(c)
            case .failed, .cancelled:
                self.q.async {
                    if self.conn === c { self.conn = nil; self.setClient(false) }
                }
            default: break
            }
        }
        c.start(queue: q)
    }

    // Читаем и выбрасываем входящие данные, чтобы заметить закрытие соединения.
    private func readLoop(_ c: NWConnection) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 4096) { [weak self] _, _, complete, err in
            guard let self = self else { return }
            if err != nil || complete { c.cancel(); return }
            self.readLoop(c)
        }
    }

    func send(_ data: Data, isVideo: Bool, isKey: Bool) {
        q.async {
            guard let c = self.conn, case .ready = c.state else { return }
            if isVideo {
                if self.waitingKey {
                    if !isKey { return }
                    self.waitingKey = false
                } else if !isKey && self.pendingVideo >= 4 {
                    // Канал не успевает: роняем дельта-кадры, ждём новый кейфрейм (минимум задержки)
                    self.waitingKey = true
                    self.onRequestKeyframe?()
                    return
                }
                self.pendingVideo += 1
            }
            c.send(content: data, completion: .contentProcessed { [weak self] _ in
                if isVideo { self?.q.async { self?.pendingVideo -= 1 } }
            })
        }
    }
}
