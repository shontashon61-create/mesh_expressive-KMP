// Local Foundation-only smoke tests. Run using swiftc (see README in the handoff).
import Foundation

@main
struct WidgetChecks {
    static func main() throws {
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let host = "ru.mesh.expressive"
        precondition(WidgetStorage.groupIDs(hostID: host, declared: []) == ["group." + host])
        precondition(WidgetStorage.groupIDs(hostID: host + ".custom", declared: ["group." + host, "invalid"])
                     == ["group." + host + ".custom", "group." + host])
        precondition(WidgetStorage.probe(at: nil).contains("недоступна"))
        precondition(WidgetStorage.probe(at: folder).contains("Не удалось"))
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: false)
        defer { try? FileManager.default.removeItem(at: folder) }
        precondition(WidgetStorage.probe(at: folder).contains("прочитало"))
        let entries = try FileManager.default.contentsOfDirectory(atPath: folder.path)
        precondition(entries.isEmpty)

        let data = Data("""
        {"expires":86400,"festive":true,"background":-16777216,"foreground":-1,"accent":-5514,"lessons":[
            {"number":1,"subject":"Физика","room":"305","start":36000,"end":38700},
            {"number":2,"subject":"История","room":"","start":39600,"end":42300}
        ]}
        """.utf8)
        let day = try JSONDecoder().decode(WidgetDay.self, from: data)
        func date(_ seconds: TimeInterval) -> Date { Date(timeIntervalSince1970: seconds) }
        precondition(day.festive && day.lessons[1].room.isEmpty)
        precondition(day.status(at: date(35999)).next?.number == 1)
        precondition(day.status(at: date(36000)).current?.number == 1)
        precondition(day.status(at: date(38699)).next?.number == 2)
        precondition(day.status(at: date(38700)).current == nil)
        precondition(day.status(at: date(38700)).next?.subject == "История")
        precondition(day.status(at: date(39600)).current?.number == 2)
        precondition(day.status(at: date(42300)).next == nil)
        precondition(day.status(at: date(86400)).current == nil)
        precondition(day.dates(from: date(37000), legacyRing: false).map { $0.timeIntervalSince1970 }
                     == [37000, 38700, 39600, 42300, 86400])
        let oldDates = day.dates(from: date(36000), legacyRing: true)
        precondition(oldDates.contains(date(36300)) && oldDates == Array(Set(oldDates)).sorted())
        precondition(day.dates(from: date(87000), legacyRing: true) == [date(87000)])
        print("18 checks passed: App Group probe, JSON schema, schedule boundaries, expiry and timeline")
    }
}
