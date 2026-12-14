import SwiftUI
import WidgetKit

private struct Entry: TimelineEntry {
    let date: Date
    let day: WidgetDay?

    static let preview: Entry = {
        let now = Date()
        let t = now.timeIntervalSince1970
        let lesson = WidgetLesson(number: 3, subject: "Геометрия", room: "Каб. 305", start: t - 1200, end: t + 1500)
        let next = WidgetLesson(number: 4, subject: "Физика", room: "Каб. 207", start: t + 2100, end: t + 4800)
        return Entry(date: now, day: WidgetDay(
            expires: t + 7200, festive: true, background: 0x102641, foreground: 0xF2F9FF,
            accent: 0x89F2CC, lessons: [lesson, next]
        ))
    }()
}

private struct Provider: TimelineProvider {
    func placeholder(in context: Context) -> Entry { .preview }

    func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) {
        let now = Date()
        completion(context.isPreview ? .preview : Entry(date: now, day: read(at: now)))
    }

    private func read(at date: Date) -> WidgetDay? {
        guard let url = WidgetStorage.scheduleURL,
              let data = try? Data(contentsOf: url),
              let day = try? JSONDecoder().decode(WidgetDay.self, from: data),
              date < day.midnight else { return nil }
        return day
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) {
        let now = Date()
        guard let day = read(at: now) else {
            completion(Timeline(entries: [Entry(date: now, day: nil)], policy: .after(now.addingTimeInterval(3600))))
            return
        }
        let legacy: Bool
        if #available(iOS 16.0, *) { legacy = false } else { legacy = true }
        let entries = day.dates(from: now, legacyRing: legacy).map {
            Entry(date: $0, day: $0 < day.midnight ? day : nil)
        }
        completion(Timeline(entries: entries, policy: .atEnd))
    }
}

private extension Color {
    init(meshRGB color: Int) {
        self.init(
            red: Double((color >> 16) & 255) / 255,
            green: Double((color >> 8) & 255) / 255,
            blue: Double(color & 255) / 255
        )
    }
}

private struct NowView: View {
    let entry: Entry

    private var background: Color { Color(meshRGB: entry.day?.background ?? 0x102641) }
    private var foreground: Color { Color(meshRGB: entry.day?.foreground ?? 0xF2F9FF) }
    private var mint: Color { Color(meshRGB: entry.day?.accent ?? 0x89F2CC) }

    var body: some View {
        if #available(iOS 17.0, *) {
            content.containerBackground(for: .widget) { background }
        } else {
            content.padding(14).background(background)
        }
    }

    private var content: some View {
        VStack(alignment: .leading, spacing: 5) {
            if let day = entry.day {
                let state = day.status(at: entry.date)
                if let current = state.current {
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 4) {
                            HStack {
                                badge(current.number > 0 ? "УРОК \(current.number)" : "УРОК")
                                Text("до \(time(current.ends))").font(.caption.weight(.medium))
                            }
                            Text(current.subject).font(.system(size: 23, weight: .bold, design: .rounded))
                                .lineLimit(1).minimumScaleFactor(0.65)
                            if !current.room.isEmpty {
                                Label(current.room, systemImage: "door.left.hand.open")
                                    .font(.subheadline.weight(.medium)).lineLimit(1)
                            }
                        }
                        Spacer(minLength: 0)
                        countdown(current)
                    }
                    if let next = state.next {
                        Text("Далее: \(description(next))")
                            .font(.caption).lineLimit(1).foregroundColor(foreground.opacity(0.85))
                    } else {
                        Text("Последний урок").font(.caption)
                    }
                } else if let next = state.next {
                    badge(day.lessons.first == next ? "ПЕРВЫЙ УРОК" : "ПЕРЕМЕНА")
                    Text(description(next)).font(.headline).lineLimit(2)
                    Text("Начало в \(time(next.begins))").font(.subheadline)
                } else {
                    badge("СЕГОДНЯ")
                    Text(day.lessons.isEmpty ? "Уроков нет" : "Уроки закончились").font(.headline)
                }
                if day.festive { WinterStrip().frame(height: 22) }
            } else {
                badge("ЧТО СЕЙЧАС")
                Text("Открой МЭШ").font(.headline)
                Text("Включи виджет в настройках и обнови расписание на сегодня.")
                    .font(.caption).fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .foregroundColor(foreground)
        .privacySensitive()
    }

    private func description(_ lesson: WidgetLesson) -> String {
        [lesson.room, lesson.subject].filter { !$0.isEmpty }.joined(separator: ", ")
    }

    private func time(_ date: Date) -> String {
        let calendar = Calendar.current
        return String(format: "%02d:%02d", calendar.component(.hour, from: date), calendar.component(.minute, from: date))
    }

    private func badge(_ title: String) -> some View {
        Text(title).font(.system(size: 11, weight: .heavy, design: .rounded))
            .foregroundColor(background).padding(.horizontal, 9).padding(.vertical, 4)
            .background(mint, in: Capsule())
    }

    private func countdown(_ lesson: WidgetLesson) -> some View {
        ZStack {
            Circle().stroke(mint.opacity(0.2), lineWidth: 4)
            if #available(iOS 16.0, *) {
                let interval = lesson.begins...lesson.ends
                ProgressView(timerInterval: interval, countsDown: true) { EmptyView() } currentValueLabel: { EmptyView() }
                    .progressViewStyle(.circular).tint(mint)
                Text(timerInterval: interval, countsDown: true, showsHours: false)
                    .multilineTextAlignment(.center).frame(width: 56)
            } else {
                let remaining = lesson.ends.timeIntervalSince(entry.date) / (lesson.end - lesson.start)
                Circle().trim(from: 0, to: CGFloat(max(0, min(1, remaining))))
                    .stroke(mint, style: StrokeStyle(lineWidth: 4, lineCap: .round)).rotationEffect(.degrees(-90))
                Text(lesson.ends, style: .timer).multilineTextAlignment(.center).frame(width: 56)
            }
        }
        .frame(width: 68, height: 68)
        .font(.system(size: 15, weight: .bold, design: .rounded).monospacedDigit())
        .foregroundColor(mint)
    }
}

private struct WinterStrip: View {
    var body: some View {
        ZStack {
            Capsule().fill(Color.cyan.opacity(0.16)).frame(height: 3).offset(y: 8)
            HStack(spacing: 0) {
                Text("🎄")
                Spacer()
                Text("⛄")
                Spacer()
                // An igloo built from a snowy dome, ice bricks and a dark entrance.
                ZStack(alignment: .bottom) {
                    Capsule().fill(Color.white).frame(width: 28, height: 24).offset(y: 8)
                    Rectangle().fill(Color.cyan.opacity(0.35)).frame(width: 25, height: 1).offset(y: -8)
                    Capsule().fill(Color.blue.opacity(0.22)).frame(width: 1, height: 8).offset(x: -5, y: -8)
                    Capsule().fill(Color(red: 0.1, green: 0.24, blue: 0.4)).frame(width: 9, height: 15).offset(x: 4, y: 6)
                }.frame(width: 28, height: 20, alignment: .bottom).clipped()
                Spacer()
                Text("🔥")
            }
            .font(.system(size: 18)).padding(.horizontal, 7)
        }.accessibilityHidden(true)
    }
}

@main
struct MeshNow: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: WidgetStorage.kind, provider: Provider()) { entry in
            NowView(entry: entry)
        }
        .configurationDisplayName("Что сейчас")
        .description("Текущий урок, кабинет и время до звонка.")
        .supportedFamilies([.systemMedium])
    }
}
