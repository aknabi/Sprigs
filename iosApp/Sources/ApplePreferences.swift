import Network
import SwiftUI

@MainActor final class PhotoPreferences: ObservableObject {
  static let shared = PhotoPreferences()
  enum Mode: String, CaseIterable {
    case automatic, wifi, manual
    var title: LocalizedStringKey {
      switch self {
      case .automatic: return "photos_auto"
      case .wifi: return "photos_wifi"
      case .manual: return "photos_manual"
      }
    }
  }
  @Published var mode: Mode {
    didSet { UserDefaults.standard.set(mode.rawValue, forKey: "photoDownloads") }
  }
  @Published private var online: Bool?
  @Published private var wifi = false
  private let monitor = NWPathMonitor()
  private init() {
    mode = Mode(rawValue: UserDefaults.standard.string(forKey: "photoDownloads") ?? "") ?? .automatic
    monitor.pathUpdateHandler = { [weak self] path in
      let connected = path.status == .satisfied
      let wireless = connected && path.usesInterfaceType(.wifi) && !path.isExpensive
      Task { @MainActor in
        self?.online = connected
        self?.wifi = wireless
      }
    }
    monitor.start(queue: DispatchQueue(label: "sprigs.photos.network"))
  }
  var offline: Bool { online == false }
  var automatic: Bool { !offline && (mode == .automatic || (mode == .wifi && wifi)) }
}

@MainActor struct NavigationReportSheet: View {
  @Environment(\.dismiss) private var dismiss
  @State private var enabled = NavigationReport.shared.enabled
  @State private var preview = NavigationReport.shared.preview
  var body: some View {
    NavigationStack {
      Form {
        Section {
          Toggle("report_record", isOn: $enabled)
            .onChange(of: enabled) { _, value in
              NavigationReport.shared.enable(value)
              preview = NavigationReport.shared.preview
            }
        } footer: { Text("report_info") }
        if enabled {
          Section {
            Text(verbatim: preview).font(.body.monospaced()).textSelection(.enabled)
            ShareLink(item: preview) { Label("report_share", systemImage: "square.and.arrow.up") }
            Button("report_clear", role: .destructive) {
              NavigationReport.shared.enable(true)
              preview = NavigationReport.shared.preview
            }
          }
        }
      }.navigationTitle("report_title")
        .toolbar { Button("Done") { dismiss() } }
    }.frame(minWidth: 280, minHeight: 320)
  }
}
