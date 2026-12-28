import HealthKit
import SwiftUI
import WidgetKit
import XCTest
@testable import Ebbflow

final class HealthTests: XCTestCase {
    private func o(_ d: String, _ k: String) -> Origin { Origin(app: "a", device: d, kind: k) }
    private func t(_ h: Double) -> Date { Date(timeIntervalSince1970: 1_789_999_200 + h * 3600) }

    func testAppleDevicesAreToldApartByTheirHardware() {
        let w = HealthReader.origin(app: "com.apple.health.1234", source: "Sam's Watch", product: "Watch7,1", maker: "Apple Inc.", model: "Watch", name: "Apple Watch", hardware: "Watch7,1", byHand: false)
        XCTAssertEqual(w, Origin(app: "com.apple.health", appName: "Health", device: "Apple Watch Series 9", kind: "watch"))
        let p = HealthReader.origin(app: "com.apple.health.99", source: "Sam's iPhone", product: "iPhone17,1", maker: "Apple Inc.", model: "iPhone", name: "iPhone", hardware: "iPhone17,1", byHand: false)
        XCTAssertEqual(p.kind, "phone")
        XCTAssertFalse(p.device!.contains("Sam"), "a person's name never becomes a device's")
    }

    func testARingWrittenByItsPhoneAppIsStillARing() {
        let r = HealthReader.origin(app: "com.ouraring.oura", source: "Oura", product: "iPhone17,1", maker: nil, model: nil, name: nil, hardware: nil, byHand: false)
        XCTAssertEqual(r.kind, "ring")
    }

    func testKinds() {
        XCTAssertEqual(HealthReader.kind("garmin forerunner 265"), "watch")
        XCTAssertEqual(HealthReader.kind("polar h10"), "chest_strap")
        XCTAssertEqual(HealthReader.kind("whoop 5"), "band")
        XCTAssertEqual(HealthReader.kind("some app"), "unknown")
    }

    func testLooseSleepStretchesBecomeOneNight() {
        let ring = o("Ring", "ring"), phone = o("iPhone", "phone")
        func bit(_ a: Double, _ b: Double, _ s: Night.Stage?, _ who: Origin) -> HealthReader.Bit { .init(from: t(a), until: t(b), stage: s, origin: who, zone: "UTC") }
        let nights = HealthReader.nights([bit(0, 8, nil, ring), bit(0.2, 3, .light, ring), bit(3, 4, .deep, ring), bit(4, 4.2, .awake, ring), bit(4.2, 7.5, .rem, ring), bit(-0.5, 8.2, nil, phone)])
        XCTAssertEqual(nights.count, 2)
        let mine = nights.first { $0.origin == ring }!
        XCTAssertEqual(mine.parts.count, 4); XCTAssertEqual(mine.from, t(0.2)); XCTAssertEqual(mine.until, t(7.5))
        XCTAssertTrue(nights.first { $0.origin == phone }!.parts.isEmpty)
    }

    func testQuartersNeverMixDevices() {
        func r(_ at: Double, _ v: Double, _ who: Origin) -> Reading { Reading(key: "hr", at: t(at), until: nil, value: v, unit: "bpm", origin: who, zone: "UTC") }
        let q = HealthReader.quarters([r(0.01, 60, o("A", "watch")), r(0.1, 70, o("A", "watch")), r(0.1, 90, o("B", "ring")), r(0.3, 80, o("A", "watch"))], mean: true)
        XCTAssertEqual(q.map(\.value).sorted(), [65, 80, 90])
    }

    func testFocusStretches() {
        let e: [FocusLog.Event] = [.init(at: t(1), on: true), .init(at: t(2), on: true), .init(at: t(3), on: false), .init(at: t(5), on: true)]
        XCTAssertEqual(FocusLog.spans(e, now: t(6)), [t(1)...t(3), t(5)...t(6)])
    }

    func testEveryHealthTypeResolves() { for h in HealthTypes.all { XCTAssertNotNil(h.sampleType); if case .amount = h.shape { XCTAssertTrue(HKQuantityType(.init(rawValue: h.id)).is(compatibleWith: h.hkUnit), h.name) } } }

    /// The engine and the app must agree on every name in every picture.
    func testEveryPictureOfTheSampleCanBeRead() async throws {
        let e = Engine(); await e.enterSample()
        let t: TodayView? = await e.ask { $0.today(day: 0, like: -1) }; XCTAssertGreaterThan(t?.rows.count ?? 0, 5); XCTAssertEqual(t?.sample, true)
        let m: MeasureView? = await e.ask { $0.measure(key: "sleep.minutes", day: 0, like: -1) }; XCTAssertEqual(m?.hours.count, 24)
        let w: WeeksView? = await e.ask { $0.weeks() }; XCTAssertEqual(w?.traces.first?.days.count, 84)
        let y: YearView? = await e.ask { $0.year(key: "steps", weekday: 0) }; XCTAssertEqual(y?.week.count, 7)
        let h: HabitsView? = await e.ask { $0.habits(back: 0) }; XCTAssertEqual(h?.tests.count, 1)
        let g: RiverPicture? = await e.ask { $0.river(sources: false, id: "", month: -1, type: 1, up: 0, down: 0, side: 0) }; XCTAssertEqual(g?.main?.key, g?.mains.first?.key); XCTAssertFalse(g?.streams.isEmpty ?? true); XCTAssertEqual(g?.streams.first?.left.count, 49)
        let s: RiverPicture? = await e.ask { $0.river(sources: true, id: "", month: -1, type: 1, up: 0, down: 0, side: 0) }; XCTAssertEqual(s?.ruled, true)
        let l: [LinkView]? = await e.ask { $0.links() }; let first = try XCTUnwrap(l?.first)
        let p: LinkPicture? = await e.ask { $0.link(x: first.a, y: first.b, lag: Int32(first.lag)) }; XCTAssertGreaterThan(p?.dots.count ?? 0, 27)
        // Yesterday, because soon after midnight today has no steps yet.
        let day = Date.now.epochDay - 1, d: DayPicture? = await e.ask { $0.day(day: day, key: "steps") }; XCTAssertEqual(d?.devices.count, 2)
        let set: SettingsPicture? = await e.ask { $0.settings() }; XCTAssertEqual(set?.devices.count, 3)
        let r: RulePicture? = await e.ask { $0.rule(key: "steps") }; XCTAssertEqual(r?.devices.count, 2)
        let plan: TestPlan? = await e.ask { $0.plan() }; XCTAssertEqual(plan?.lengths, [28, 42, 56])
        let re: [Reminder]? = await e.ask { $0.reminders() }; XCTAssertNotNil(re)
    }

    /// Each room on two hundred days, the first time and again. A Mac is quicker than a phone, so the bar is low.
    func testRoomsOpenQuickly() async {
        let e = Engine(); var lines: [String] = []; let clock = ContinuousClock()
        let made = await clock.measure { await e.enterSample() }; lines.append("sample \(made), \(await e.words { $0.took } ?? "")")
        for (name, read) in [("today", { $0.today(day: 0, like: -1) }), ("today again", { $0.today(day: 0, like: -1) }), ("day", { $0.day(day: 0, key: "steps") }), ("weeks", { $0.weeks() }), ("year", { $0.year(key: "steps", weekday: 0) }),
                             ("habits", { $0.habits(back: 0) }), ("graph", { $0.river(sources: false, id: "", month: -1, type: 1, up: 0, down: 0, side: 0) }), ("graph again", { $0.river(sources: false, id: "steps", month: -1, type: 1, up: 0, down: 0, side: 0) }), ("links", { $0.links() }), ("settings", { $0.settings() })] as [(String, @Sendable (Book) -> String?)] {
            let took = await clock.measure { _ = await e.words(read) }
            lines.append("\(name) \(took)"); XCTAssertLessThan(took, .seconds(5), name)
        }
        let a = XCTAttachment(string: lines.joined(separator: "\n")); a.name = "timing"; a.lifetime = .keepAlways; add(a)
    }

    /// The widgets' faces, drawn as pictures.
    @MainActor func testWidgetFaces() {
        let sizes: [(WidgetFamily, CGSize, String)] = [(.systemSmall, CGSize(width: 126, height: 126), "small"), (.systemMedium, CGSize(width: 306, height: 126), "medium"), (.systemLarge, CGSize(width: 306, height: 322), "large")]
        for scheme in [ColorScheme.light, .dark] {
            for (family, size, name) in sizes {
                func draw(_ v: some View, _ what: String) {
                    let r = ImageRenderer(content: v.frame(width: size.width, height: size.height).padding(16).background(Look.ground).environment(\.colorScheme, scheme)); r.scale = 3
                    guard let i = r.uiImage else { return XCTFail(what) }
                    let a = XCTAttachment(image: i); a.name = "\(what)-\(name)-\(scheme == .dark ? "dark" : "light")"; a.lifetime = .keepAlways; add(a)
                }
                draw(TodayFace(glance: .example, family: family), "today")
                if family != .systemLarge { draw(LogFace(quick: Glance.example.quick, family: family), "log") }
            }
        }
    }

    func testDaysAreTheSameInEveryZone() {
        for id in ["Asia/Kolkata", "Europe/London", "Pacific/Apia", "America/St_Johns"] { let z = TimeZone(identifier: id)!; for d in [Int64(0), 20_812, 20_900] { XCTAssertEqual(d.date(z).epochDay(z), d, id); XCTAssertEqual(d.date(z).addingTimeInterval(80_000).epochDay(z), d, id) } }
    }
    func testDaysCrossToTheEngineAndBack() { for back in [0, 1, 40, 400] { let d = Calendar.current.startOfDay(for: .now.addingTimeInterval(Double(-back) * 86_400)); XCTAssertEqual(d.epochDay.date, d) } }
}
