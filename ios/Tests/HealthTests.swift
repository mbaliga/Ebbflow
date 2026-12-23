import HealthKit
import XCTest
@testable import Ebbflow

final class HealthTests: XCTestCase {
    private func o(_ d: String, _ k: String) -> Origin { Origin(app: "a", device: d, kind: k) }
    private func t(_ h: Double) -> Date { Date(timeIntervalSince1970: 1_790_000_000 / 900 * 900 + h * 3600) }

    func testAppleDevicesAreToldApartByTheirHardware() {
        let w = HealthReader.origin(app: "com.apple.health.1234", source: "Sam's Watch", product: "Watch7,1", maker: "Apple Inc.", model: "Watch", name: "Apple Watch", hardware: "Watch7,1", byHand: false)
        XCTAssertEqual(w, Origin(app: "com.apple.health", device: "Apple Watch Series 9", kind: "watch"))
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

    func testCellsShareTheWholeSphere() {
        let tissue = Tissue(cells: (0..<24).map { Cell(id: "\($0)", label: "", family: .allCases[$0 % 8], weight: 1) })
        XCTAssertTrue(tissue.cells.allSatisfy { $0.wall.count >= 3 })
    }
}
