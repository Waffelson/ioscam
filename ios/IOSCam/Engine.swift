import SwiftUI
import AVFoundation
import Darwin

final class StreamEngine: ObservableObject {
    @Published var settings: StreamSettings { didSet { settings.save() } }
    @Published var running = false
    @Published var clientConnected = false
    @Published var status = "Остановлено"
    @Published var cameras: [AVCaptureDevice] = []
    @Published var addresses: [String] = []

    private let capture = CaptureController()
    private let server = StreamServer()
    private var encoder: VideoEncoder?
    private let audioConv = AudioConv()

    init() {
        settings = StreamSettings.load()
        cameras = CaptureController.cameras()
        if !cameras.contains(where: { $0.uniqueID == settings.cameraID }) {
            let def = cameras.first(where: { $0.position == .back && $0.deviceType == .builtInWideAngleCamera }) ?? cameras.first
            settings.cameraID = def?.uniqueID ?? ""
        }
        normalize()
        addresses = Self.localAddresses()
    }

    // MARK: - Derived UI state

    var device: AVCaptureDevice? { cameras.first { $0.uniqueID == settings.cameraID } }

    var resolutions: [Mode] { device.map { CaptureController.resolutions(for: $0) } ?? [] }

    var fpsOptions: [Int] {
        guard let d = device else { return [30] }
        return [24, 30, 60].filter {
            CaptureController.pickFormat(d, w: settings.width, h: settings.height, fps: $0, hdr: false) != nil
        }
    }

    var hdrSupported: Bool {
        guard let d = device else { return false }
        return CaptureController.pickFormat(d, w: settings.width, h: settings.height, fps: settings.fps, hdr: true) != nil
    }

    func normalize() {
        guard device != nil else { return }
        let res = resolutions
        if !res.contains(Mode(w: settings.width, h: settings.height)),
           let r = res.first(where: { $0.w <= 1920 }) ?? res.first {
            settings.width = r.w
            settings.height = r.h
        }
        let f = fpsOptions
        if !f.contains(settings.fps) { settings.fps = f.contains(30) ? 30 : (f.first ?? 30) }
        if settings.hdr && !hdrSupported { settings.hdr = false }
        if settings.hdr { settings.hevc = true }
    }

    // MARK: - Start / stop

    func start() {
        addresses = Self.localAddresses()
        AVCaptureDevice.requestAccess(for: .video) { ok in
            DispatchQueue.main.async {
                guard ok else { self.status = "Нет доступа к камере (Настройки → Конфиденциальность)"; return }
                if self.settings.audio {
                    AVCaptureDevice.requestAccess(for: .audio) { _ in
                        DispatchQueue.main.async { self.startAuthorized() }
                    }
                } else {
                    self.startAuthorized()
                }
            }
        }
    }

    private func startAuthorized() {
        let s = settings
        do {
            if s.audio {
                let a = AVAudioSession.sharedInstance()
                try a.setCategory(.record, mode: .videoRecording, options: [])
                try a.setActive(true)
            }
            try capture.configure(s)

            let useHEVC = s.hevc || s.hdr
            let hello: [String: Any] = [
                "v": 1, "codec": useHEVC ? "hevc" : "h264", "hdr": s.hdr,
                "audio": s.audio, "sampleRate": 48000, "channels": 1
            ]
            let helloData = try JSONSerialization.data(withJSONObject: hello)

            server.onRequestKeyframe = { [weak self] in self?.encoder?.requestKeyframe() }
            server.onClient = { [weak self] c in
                DispatchQueue.main.async {
                    guard let self = self, self.running else { return }
                    self.clientConnected = c
                    self.status = c ? "Клиент подключён, идёт трансляция" : "Ожидание подключения…"
                }
            }
            try server.start(port: UInt16(clamping: s.port), hello: helloData)

            capture.onVideo = { [weak self] sb in self?.handleVideo(sb, s) }
            capture.onAudio = { [weak self] sb in self?.handleAudio(sb) }
            capture.start()
            UIApplication.shared.isIdleTimerDisabled = true
            running = true
            status = "Ожидание подключения…"
        } catch {
            status = "Ошибка: \(error.localizedDescription)"
        }
    }

    func stop() {
        capture.onVideo = nil
        capture.onAudio = nil
        capture.stop()
        server.stop()
        capture.queue.async { [weak self] in
            self?.encoder?.stop()
            self?.encoder = nil
        }
        UIApplication.shared.isIdleTimerDisabled = false
        running = false
        clientConnected = false
        status = "Остановлено"
    }

    // MARK: - Pipelines (вызываются на очередях захвата)

    private func handleVideo(_ sb: CMSampleBuffer, _ s: StreamSettings) {
        guard server.hasClient, let pb = CMSampleBufferGetImageBuffer(sb) else { return }
        if encoder == nil {
            let e = VideoEncoder(hevc: s.hevc || s.hdr, hdr: s.hdr)
            e.onFrame = { [weak self] data, key, pts in
                let pkt = Packet.make(type: .video, flags: key ? 1 : 0, pts: pts, payload: data)
                self?.server.send(pkt, isVideo: true, isKey: key)
            }
            guard e.start(width: CVPixelBufferGetWidth(pb), height: CVPixelBufferGetHeight(pb),
                          fps: s.fps, bitrate: s.bitrateMbps * 1_000_000) else { return }
            encoder = e
        }
        encoder?.encode(pb, pts: CMSampleBufferGetPresentationTimeStamp(sb))
    }

    private func handleAudio(_ sb: CMSampleBuffer) {
        guard server.hasClient, let payload = audioConv.convert(sb), !payload.isEmpty else { return }
        let t = max(0, CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sb)))
        let pkt = Packet.make(type: .audio, flags: 0, pts: UInt64(t * 1_000_000), payload: payload)
        server.send(pkt, isVideo: false, isKey: false)
    }

    // MARK: - Network info

    static func localAddresses() -> [String] {
        var res: [String] = []
        var ifa: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifa) == 0, let first = ifa else { return res }
        defer { freeifaddrs(ifa) }
        for p in sequence(first: first, next: { $0.pointee.ifa_next }) {
            let f = p.pointee
            guard let sa = f.ifa_addr, sa.pointee.sa_family == UInt8(AF_INET) else { continue }
            let name = String(cString: f.ifa_name)
            guard name.hasPrefix("en") || name.hasPrefix("bridge") else { continue }
            var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
            if getnameinfo(sa, socklen_t(sa.pointee.sa_len), &host, socklen_t(host.count), nil, 0, NI_NUMERICHOST) == 0 {
                let ip = String(cString: host)
                if !ip.hasPrefix("169.254") { res.append(ip) }
            }
        }
        return res
    }
}


/// Приводит звук микрофона к PCM s16le, 48 кГц, mono.
final class AudioConv {
    private let outFormat = AVAudioFormat(commonFormat: .pcmFormatInt16, sampleRate: 48000, channels: 1, interleaved: true)!
    private var converter: AVAudioConverter?
    private var inFormat: AVAudioFormat?

    func convert(_ sb: CMSampleBuffer) -> Data? {
        guard let fd = CMSampleBufferGetFormatDescription(sb) else { return nil }
        let inFmt = AVAudioFormat(cmAudioFormatDescription: fd)
        if converter == nil || inFormat != inFmt {
            converter = AVAudioConverter(from: inFmt, to: outFormat)
            inFormat = inFmt
        }
        guard let conv = converter else { return nil }
        let frames = AVAudioFrameCount(CMSampleBufferGetNumSamples(sb))
        guard frames > 0, let inBuf = AVAudioPCMBuffer(pcmFormat: inFmt, frameCapacity: frames) else { return nil }
        inBuf.frameLength = frames
        guard CMSampleBufferCopyPCMDataIntoAudioBufferList(sb, at: 0, frameCount: Int32(frames),
                                                           into: inBuf.mutableAudioBufferList) == noErr else { return nil }
        let cap = AVAudioFrameCount(Double(frames) * 48000.0 / inFmt.sampleRate) + 64
        guard let outBuf = AVAudioPCMBuffer(pcmFormat: outFormat, frameCapacity: cap) else { return nil }
        var fed = false
        var err: NSError?
        conv.convert(to: outBuf, error: &err) { _, status in
            if fed { status.pointee = .noDataNow; return nil }
            fed = true
            status.pointee = .haveData
            return inBuf
        }
        if err != nil { return nil }
        guard let ch = outBuf.int16ChannelData, outBuf.frameLength > 0 else { return nil }
        return Data(bytes: ch[0], count: Int(outBuf.frameLength) * 2)
    }
}
