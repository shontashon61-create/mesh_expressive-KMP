import Foundation

struct WidgetLesson: Decodable, Equatable {
    let number: Int
    let subject: String
    let room: String
    let start: TimeInterval
    let end: TimeInterval

    var begins: Date { Date(timeIntervalSince1970: start) }
    var ends: Date { Date(timeIntervalSince1970: end) }
}

struct WidgetDay: Decodable {
    let expires: TimeInterval
    let festive: Bool
    let background: Int
    let foreground: Int
    let accent: Int
    let lessons: [WidgetLesson]

    var midnight: Date { Date(timeIntervalSince1970: expires) }

    func status(at date: Date) -> (current: WidgetLesson?, next: WidgetLesson?) {
        guard date < midnight else { return (nil, nil) }
        let current = lessons.first { $0.begins <= date && date < $0.ends }
        let next = lessons.first { $0.begins >= (current?.ends ?? date) && $0.begins > date }
        return (current, next)
    }

    // WidgetKit may coalesce entries. Native timer views do the fine-grained countdown;
    // lesson changes and expiry must not depend on getting a reload from the system.
    func dates(from now: Date, legacyRing: Bool) -> [Date] {
        guard now < midnight else { return [now] }
        var dates: Set<Date> = [now, midnight]
        for lesson in lessons where lesson.ends > now && lesson.ends <= midnight {
            if lesson.begins > now { dates.insert(lesson.begins) }
            dates.insert(lesson.ends)
            if legacyRing {
                var point = max(lesson.begins, now).addingTimeInterval(300)
                while point < lesson.ends {
                    dates.insert(point)
                    point.addTimeInterval(300)
                }
            }
        }
        return dates.sorted()
    }
}
