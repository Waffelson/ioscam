import SwiftUI
import AVFoundation

struct ContentView: View {
    @StateObject private var e = StreamEngine()

    private var resolutionBinding: Binding<Mode> {
        Binding(
            get: { Mode(w: e.settings.width, h: e.settings.height) },
            set: { e.settings.width = $0.w; e.settings.height = $0.h }
        )
    }

    var body: some View {
        NavigationView {
            Form {
                Section(header: Text("Видео")) {
                    Picker("Камера", selection: $e.settings.cameraID) {
                        ForEach(e.cameras, id: \.uniqueID) { Text($0.localizedName).tag($0.uniqueID) }
                    }
                    Picker("Разрешение", selection: resolutionBinding) {
                        ForEach(e.resolutions) { Text("\($0.w)×\($0.h)").tag($0) }
                    }
                    Picker("Частота кадров", selection: $e.settings.fps) {
                        ForEach(e.fpsOptions, id: \.self) { Text("\($0) fps").tag($0) }
                    }
                    Picker("Кодек", selection: $e.settings.hevc) {
                        Text("H.264").tag(false)
                        Text("HEVC").tag(true)
                    }
                    .pickerStyle(.segmented)
                    .disabled(e.settings.hdr)
                    Toggle("HDR (HLG, HEVC 10-bit)", isOn: $e.settings.hdr)
                        .disabled(!e.hdrSupported)
                    VStack(alignment: .leading) {
                        Text("Битрейт: \(e.settings.bitrateMbps) Мбит/с")
                        Slider(value: Binding(
                            get: { Double(e.settings.bitrateMbps) },
                            set: { e.settings.bitrateMbps = Int($0) }
                        ), in: 1...60, step: 1)
                    }
                }
                .disabled(e.running)

                Section(header: Text("Звук")) {
                    Toggle("Передавать микрофон", isOn: $e.settings.audio)
                }
                .disabled(e.running)

                Section(header: Text("Подключение")) {
                    HStack {
                        Text("Порт")
                        Spacer()
                        TextField("5005", value: $e.settings.port, format: .number.grouping(.never))
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                    }
                    ForEach(e.addresses, id: \.self) { Text("Wi-Fi: \($0):\(String(e.settings.port))") }
                    Text("USB: подключите кабель и выберите режим USB в плагине OBS")
                        .font(.footnote).foregroundColor(.secondary)
                }
                .disabled(e.running)

                Section(header: Text("Статус")) {
                    Text(e.status)
                    Button(e.running ? "Остановить" : "Запустить") {
                        e.running ? e.stop() : e.start()
                    }
                    .foregroundColor(e.running ? .red : .accentColor)
                }
            }
            .navigationTitle("IOSCam")
            .onChange(of: e.settings.cameraID) { _ in e.normalize() }
            .onChange(of: e.settings.width) { _ in e.normalize() }
            .onChange(of: e.settings.height) { _ in e.normalize() }
            .onChange(of: e.settings.fps) { _ in e.normalize() }
            .onChange(of: e.settings.hdr) { on in if on { e.settings.hevc = true } }
        }
        .navigationViewStyle(.stack)
    }
}
