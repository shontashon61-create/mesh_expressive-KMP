import ComposeApp
import Foundation
import WidgetKit

final class WidgetBridge: NSObject, IOSWidgetStore {
    private let queue = DispatchQueue(label: "ru.mesh.expressive.widget.storage")

    func checkStorage() -> String {
        WidgetStorage.probe(at: WidgetStorage.directory)
    }

    func publish(payload: String?) {
        queue.async {
            guard let url = WidgetStorage.scheduleURL else { return }
            do {
                if let payload {
                    let bytes = Data(payload.utf8)
                    guard (try? Data(contentsOf: url)) != bytes else { return }
                    try bytes.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
                } else {
                    guard FileManager.default.fileExists(atPath: url.path) else { return }
                    try FileManager.default.removeItem(at: url)
                }
                WidgetCenter.shared.reloadTimelines(ofKind: WidgetStorage.kind)
            } catch {
                // Invalidate a stale schedule if replacing it failed. Never log the payload.
                try? FileManager.default.removeItem(at: url)
                WidgetCenter.shared.reloadTimelines(ofKind: WidgetStorage.kind)
            }
        }
    }
}
