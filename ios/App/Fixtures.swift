#if DEBUG
import Foundation
import HealthKit

/// Puts a made-up month into the simulator's Health, from a watch, a ring and a phone at once. Debug builds only.
enum Fixtures {
    static let journey = ProcessInfo.processInfo.environment["EBBFLOW_JOURNEY"]

    /// Each walk through the screens begins with an empty record.
    static func startOver() {
        guard journey != nil else { return }
        try? FileManager.default.removeItem(at: Engine.folder)
        for k in ["started", "health", "synced"] { UserDefaults.standard.removeObject(forKey: k) }
    }

    static func fillHealth() async throws {
        let store = HKHealthStore()
        let steps = HKQuantityType(.stepCount), hr = HKQuantityType(.heartRate), rest = HKQuantityType(.restingHeartRate), sleep = HKCategoryType(.sleepAnalysis), water = HKQuantityType(.dietaryWater)
        let write: Set<HKSampleType> = [steps, hr, rest, sleep, water, .workoutType()]
        let read: Set<HKObjectType> = Set(HealthTypes.all.filter { !$0.sensitive }.map(\.sampleType))
        // A slow simulator can let the question time out. It is asked again then.
        for _ in 0..<3 { do { try await store.requestAuthorization(toShare: write, read: read); break } catch { try? await Task.sleep(for: .seconds(5)) } }
        func device(_ maker: String, _ model: String) -> HKDevice { HKDevice(name: model, manufacturer: maker, model: model, hardwareVersion: nil, firmwareVersion: nil, softwareVersion: nil, localIdentifier: nil, udiDeviceIdentifier: nil) }
        let watch = device("Garmin", "Forerunner 265"), ring = device("Oura", "Ring 4"), phone = device("Acme", "Pocket pedometer")
        let cal = Calendar.current, today = cal.startOfDay(for: .now), bpm = HKUnit.count().unitDivided(by: .minute())
        var out: [HKSample] = []
        for back in 0..<35 {
            let day = cal.date(byAdding: .day, value: -back, to: today)!
            func at(_ h: Double) -> Date { day.addingTimeInterval(h * 3600) }
            let weekend = cal.isDateInWeekend(day), wobble = Double((back * 37) % 11) / 10
            // The same walk on the watch and the phone; at midday only the phone, because the watch is charging.
            for (h, n) in [(8.0, 2400.0), (13.0, 1500.0), (18.0, 3200.0)] where at(h + 0.5) < .now {
                let count = (n * (weekend ? 1.35 : 1) * (0.8 + wobble * 0.4)).rounded()
                if h != 13 { out.append(HKQuantitySample(type: steps, quantity: .init(unit: .count(), doubleValue: count), start: at(h), end: at(h + 0.5), device: watch, metadata: nil)) }
                out.append(HKQuantitySample(type: steps, quantity: .init(unit: .count(), doubleValue: (count * 0.92).rounded()), start: at(h), end: at(h + 0.5), device: phone, metadata: nil))
            }
            for q in stride(from: 0.0, to: 24, by: 0.5) where at(q + 0.1) < .now && q != 13 {
                out.append(HKQuantitySample(type: hr, quantity: .init(unit: bpm, doubleValue: (q < 7 ? 55 : 72) + wobble * 6), start: at(q), end: at(q), device: q < 7 ? ring : watch, metadata: nil))
            }
            if at(8) < .now {
                out.append(HKQuantitySample(type: rest, quantity: .init(unit: bpm, doubleValue: 56 + wobble * 4), start: at(7.5), end: at(7.5), device: ring, metadata: nil))
                var t = at(-0.5 + wobble)
                let long = 3600 * (0.9 + Double((back * 5) % 7) / 20)
                for (v, h) in [(HKCategoryValueSleepAnalysis.asleepCore, 1.5), (.asleepDeep, 1.2), (.awake, 0.2), (.asleepCore, 2.0), (.asleepREM, 1.6)] {
                    out.append(HKCategorySample(type: sleep, value: v.rawValue, start: t, end: t.addingTimeInterval(h * long), device: ring, metadata: nil)); t = t.addingTimeInterval(h * long)
                }
            }
            if at(11) < .now { out.append(HKQuantitySample(type: water, quantity: .init(unit: .literUnit(with: .milli), doubleValue: 250 * Double(1 + back % 4)), start: at(11), end: at(11))) }
        }
        // Right after the sheet a slow simulator's Health may not take anything yet.
        for wait in [2, 5, 10, 20] { do { return try await store.save(out) } catch { try? await Task.sleep(for: .seconds(wait)) } }
        try await store.save(out)
    }
}
#endif
