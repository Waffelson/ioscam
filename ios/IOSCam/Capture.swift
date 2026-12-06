import AVFoundation

struct Mode: Hashable, Identifiable {
    let w: Int
    let h: Int
    var id: String { "\(w)x\(h)" }
}

enum CaptureError: LocalizedError {
    case noCamera, noFormat, cannotAdd
    var errorDescription: String? {
        switch self {
        case .noCamera: return "Камера не найдена"
        case .noFormat: return "Камера не поддерживает выбранный режим (разрешение/fps/HDR)"
        case .cannotAdd: return "Не удалось настроить захват"
        }
    }
}

final class CaptureController: NSObject, AVCaptureVideoDataOutputSampleBufferDelegate, AVCaptureAudioDataOutputSampleBufferDelegate {
    let session = AVCaptureSession()
    let queue = DispatchQueue(label: "cam.video", qos: .userInteractive)
    private let audioQueue = DispatchQueue(label: "cam.audio", qos: .userInteractive)
    private let controlQueue = DispatchQueue(label: "cam.control")
    var onVideo: ((CMSampleBuffer) -> Void)?
    var onAudio: ((CMSampleBuffer) -> Void)?

    // MARK: - Enumeration

    static func cameras() -> [AVCaptureDevice] {
        let types: [AVCaptureDevice.DeviceType] = [
            .builtInWideAngleCamera, .builtInUltraWideCamera, .builtInTelephotoCamera,
            .builtInDualCamera, .builtInDualWideCamera, .builtInTripleCamera, .builtInTrueDepthCamera
        ]
        let all = AVCaptureDevice.DiscoverySession(deviceTypes: types, mediaType: .video, position: .unspecified).devices
        var seen = Set<String>()
        return all.filter { seen.insert($0.uniqueID).inserted }
    }

    static func resolutions(for d: AVCaptureDevice) -> [Mode] {
        var set = Set<Mode>()
        for f in d.formats {
            let dim = CMVideoFormatDescriptionGetDimensions(f.formatDescription)
            if dim.width >= 640 && dim.width >= dim.height {
                set.insert(Mode(w: Int(dim.width), h: Int(dim.height)))
            }
        }
        return set.sorted { $0.w * $0.h > $1.w * $1.h }
    }

    private static func is10bit(_ f: AVCaptureDevice.Format) -> Bool {
        CMFormatDescriptionGetMediaSubType(f.formatDescription) == kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange
    }

    static func pickFormat(_ d: AVCaptureDevice, w: Int, h: Int, fps: Int, hdr: Bool) -> AVCaptureDevice.Format? {
        let c = d.formats.filter { f in
            let dim = CMVideoFormatDescriptionGetDimensions(f.formatDescription)
            guard Int(dim.width) == w, Int(dim.height) == h else { return false }
            guard f.videoSupportedFrameRateRanges.contains(where: {
                $0.minFrameRate <= Double(fps) && Double(fps) <= $0.maxFrameRate
            }) else { return false }
            if hdr { return is10bit(f) && f.supportedColorSpaces.contains(.HLG_BT2020) }
            return true
        }
        func score(_ f: AVCaptureDevice.Format) -> Int {
            (is10bit(f) ? 0 : 2) + (f.isVideoBinned ? 0 : 1)
        }
        return c.max { score($0) < score($1) }
    }

    // MARK: - Configure

    func configure(_ s: StreamSettings) throws {
        guard let device = AVCaptureDevice(uniqueID: s.cameraID) ?? Self.cameras().first else { throw CaptureError.noCamera }
        guard let fmt = Self.pickFormat(device, w: s.width, h: s.height, fps: s.fps, hdr: s.hdr) else { throw CaptureError.noFormat }

        session.beginConfiguration()
        defer { session.commitConfiguration() }
        session.inputs.forEach { session.removeInput($0) }
        session.outputs.forEach { session.removeOutput($0) }

        let input = try AVCaptureDeviceInput(device: device)
        guard session.canAddInput(input) else { throw CaptureError.cannotAdd }
        session.addInput(input)

        try device.lockForConfiguration()
        device.activeFormat = fmt
        let dur = CMTime(value: 1, timescale: CMTimeScale(s.fps))
        device.activeVideoMinFrameDuration = dur
        device.activeVideoMaxFrameDuration = dur
        if fmt.isVideoHDRSupported {
            device.automaticallyAdjustsVideoHDREnabled = false
            device.isVideoHDREnabled = s.hdr
        }
        if s.hdr {
            if fmt.supportedColorSpaces.contains(.HLG_BT2020) { device.activeColorSpace = .HLG_BT2020 }
        } else if fmt.supportedColorSpaces.contains(.sRGB) {
            device.activeColorSpace = .sRGB
        }
        device.unlockForConfiguration()

        let vo = AVCaptureVideoDataOutput()
        let pf = s.hdr ? kCVPixelFormatType_420YpCbCr10BiPlanarVideoRange
                       : kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
        vo.videoSettings = [kCVPixelBufferPixelFormatTypeKey as String: pf]
        vo.alwaysDiscardsLateVideoFrames = true
        vo.setSampleBufferDelegate(self, queue: queue)
        guard session.canAddOutput(vo) else { throw CaptureError.cannotAdd }
        session.addOutput(vo)
        if let c = vo.connection(with: .video) {
            if #available(iOS 17.0, *) {
                if c.isVideoRotationAngleSupported(0) { c.videoRotationAngle = 0 }
            } else if c.isVideoOrientationSupported {
                c.videoOrientation = .landscapeRight
            }
        }

        if s.audio, let mic = AVCaptureDevice.default(for: .audio),
           let ai = try? AVCaptureDeviceInput(device: mic), session.canAddInput(ai) {
            session.addInput(ai)
            let ao = AVCaptureAudioDataOutput()
            ao.audioSettings = [
                AVFormatIDKey: kAudioFormatLinearPCM,
                AVSampleRateKey: 48000,
                AVNumberOfChannelsKey: 1,
                AVLinearPCMBitDepthKey: 16,
                AVLinearPCMIsFloatKey: false,
                AVLinearPCMIsBigEndianKey: false,
                AVLinearPCMIsNonInterleaved: false
            ]
            ao.setSampleBufferDelegate(self, queue: audioQueue)
            if session.canAddOutput(ao) { session.addOutput(ao) }
        }
    }

    func start() { controlQueue.async { if !self.session.isRunning { self.session.startRunning() } } }
    func stop() { controlQueue.async { if self.session.isRunning { self.session.stopRunning() } } }

    func captureOutput(_ output: AVCaptureOutput, didOutput sampleBuffer: CMSampleBuffer, from connection: AVCaptureConnection) {
        if output is AVCaptureVideoDataOutput { onVideo?(sampleBuffer) } else { onAudio?(sampleBuffer) }
    }
}
