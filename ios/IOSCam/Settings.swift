import Foundation

struct StreamSettings: Codable, Equatable {
    var cameraID: String = ""
    var width: Int = 1920
    var height: Int = 1080
    var fps: Int = 30
    var bitrateMbps: Int = 8
    var hevc: Bool = false
    var hdr: Bool = false
    var audio: Bool = true
    var port: Int = 5005

    private static let key = "settings.v1"

    static func load() -> StreamSettings {
        guard let d = UserDefaults.standard.data(forKey: key),
              let s = try? JSONDecoder().decode(StreamSettings.self, from: d) else { return StreamSettings() }
        return s
    }

    func save() {
        if let d = try? JSONEncoder().encode(self) {
            UserDefaults.standard.set(d, forKey: Self.key)
        }
    }
}
