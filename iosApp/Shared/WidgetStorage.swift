import Foundation

enum WidgetStorage {
    static func groupIDs(hostID: String, declared: [String]) -> [String] {
        let derived = "group." + hostID
        // A signing tool may update ALTAppGroups, the bundle ID, or both.
        return [derived] + declared.filter { $0.hasPrefix("group.") && $0 != derived }
    }

    #if os(iOS)
    static let kind = "MeshNow"
    static var scheduleURL: URL? { directory?.appendingPathComponent("mesh-now-v1.json") }

    static var directory: URL? {
        let bundle = Bundle.main
        guard let id = bundle.bundleIdentifier else { return nil }
        let hostID = bundle.bundleURL.pathExtension == "appex"
            ? String(id.split(separator: ".").dropLast().joined(separator: "."))
            : id
        let declared = bundle.object(forInfoDictionaryKey: "ALTAppGroups") as? [String] ?? []
        for candidate in groupIDs(hostID: hostID, declared: declared) {
            if let url = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: candidate) {
                return url
            }
        }
        // Never fall back to an app-only directory: that would give a false positive.
        return nil
    }
    #endif

    static func probe(at directory: URL?) -> String {
        guard let directory else {
            return "App Group недоступна. Проверь, что подпись разрешает общее хранилище."
        }
        let testFile = directory.appendingPathComponent("probe-\(UUID().uuidString)")
        let marker = Data("mesh-widget-check".utf8)
        do {
            try marker.write(to: testFile, options: .atomic)
            let readBack = try Data(contentsOf: testFile)
            try FileManager.default.removeItem(at: testFile)
            guard readBack == marker else { return "Прочитанные данные не совпали с записью." }
            return "Приложение записало и прочитало данные. Доступ самого виджета нужно проверить отдельно."
        } catch {
            try? FileManager.default.removeItem(at: testFile)
            return "Не удалось записать, прочитать или удалить тестовый файл."
        }
    }
}
