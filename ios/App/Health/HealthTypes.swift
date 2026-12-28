import Foundation
import HealthKit

/// A reading as Health gave it, before the engine sees it.
struct Reading: Hashable {
    var key: String
    var at: Date
    var until: Date?
    var value: Double
    var unit: String
    var kind: Span = .sample
    var origin: Origin
    var zone: String
    var algo = "hk-raw/1"
    enum Span: String { case sample, session, day }
}

/// The device that took a reading and the app that passed it on. They are two different things.
struct Origin: Hashable {
    var app: String
    /// The app's own name, never a person's.
    var appName = ""
    var device: String?
    /// The engine's code for a kind of device: watch, ring, phone...
    var kind: String
}

struct Night: Hashable {
    enum Stage: String { case awake, light, deep, rem, asleep }
    struct Part: Hashable { var from: Date, until: Date, stage: Stage }
    var from: Date, until: Date
    var origin: Origin
    var zone: String
    var parts: [Part]
}

/// One kind of thing Ebbflow reads from Health, and what it becomes in the record.
struct HealthTypes: Identifiable, Hashable {
    enum Shape: Hashable { case amount, level, once, heart, workout, sleep, minutes, flow, mood }
    var id: String
    var name: String
    var key: String
    var unit: String
    var shape: Shape
    var sensitive = false
    /// Amounts a watch writes minute by minute are kept in quarter hours.
    var coarse = false

    static let all: [HealthTypes] = [
        .init(id: HKQuantityTypeIdentifier.stepCount.rawValue, name: "Steps", key: "steps", unit: "count", shape: .amount),
        .init(id: HKQuantityTypeIdentifier.distanceWalkingRunning.rawValue, name: "Distance", key: "distance", unit: "m", shape: .amount),
        .init(id: HKQuantityTypeIdentifier.activeEnergyBurned.rawValue, name: "Active energy", key: "energy.active", unit: "kcal", shape: .amount, coarse: true),
        .init(id: HKQuantityTypeIdentifier.flightsClimbed.rawValue, name: "Flights", key: "flights", unit: "count", shape: .amount),
        .init(id: "workout", name: "Workouts", key: "exercise.", unit: "min", shape: .workout),
        .init(id: HKQuantityTypeIdentifier.heartRate.rawValue, name: "Heart rate", key: "hr", unit: "bpm", shape: .heart),
        .init(id: HKQuantityTypeIdentifier.restingHeartRate.rawValue, name: "Resting heart rate", key: "hr.resting", unit: "bpm", shape: .once),
        .init(id: HKQuantityTypeIdentifier.heartRateVariabilitySDNN.rawValue, name: "Heart rate variability", key: "hrv.sdnn", unit: "ms", shape: .level),
        .init(id: HKQuantityTypeIdentifier.respiratoryRate.rawValue, name: "Breathing", key: "breath.rate", unit: "per min", shape: .level),
        .init(id: HKQuantityTypeIdentifier.oxygenSaturation.rawValue, name: "Blood oxygen", key: "spo2", unit: "%", shape: .level),
        .init(id: HKCategoryTypeIdentifier.sleepAnalysis.rawValue, name: "Sleep", key: "sleep.", unit: "min", shape: .sleep),
        .init(id: HKQuantityTypeIdentifier.timeInDaylight.rawValue, name: "Daylight", key: "daylight.minutes", unit: "min", shape: .amount),
        .init(id: HKCategoryTypeIdentifier.mindfulSession.rawValue, name: "Mindful minutes", key: "mindful.minutes", unit: "min", shape: .minutes),
        .init(id: HKQuantityTypeIdentifier.dietaryWater.rawValue, name: "Water", key: "water.ml", unit: "ml", shape: .amount),
        .init(id: HKQuantityTypeIdentifier.dietaryCaffeine.rawValue, name: "Caffeine", key: "caffeine.mg", unit: "mg", shape: .amount),
        // Asked for only once the person switches the signal on.
        .init(id: HKQuantityTypeIdentifier.numberOfAlcoholicBeverages.rawValue, name: "Alcohol", key: "alcohol.drinks", unit: "drinks", shape: .amount, sensitive: true),
        .init(id: HKQuantityTypeIdentifier.bodyMass.rawValue, name: "Weight", key: "weight.kg", unit: "kg", shape: .once, sensitive: true),
        .init(id: HKCategoryTypeIdentifier.menstrualFlow.rawValue, name: "Cycle", key: "cycle.flow", unit: "of 4", shape: .flow, sensitive: true),
        .init(id: "stateOfMind", name: "Mood", key: "mood", unit: "of 5", shape: .mood, sensitive: true),
    ]


    var sampleType: HKSampleType {
        switch shape {
        case .workout: HKObjectType.workoutType()
        case .mood: HKObjectType.stateOfMindType()
        case .sleep, .minutes, .flow: HKCategoryType(HKCategoryTypeIdentifier(rawValue: id))
        default: HKQuantityType(HKQuantityTypeIdentifier(rawValue: id))
        }
    }

    var hkUnit: HKUnit {
        switch unit {
        case "m": .meter()
        case "kcal": .kilocalorie()
        case "%": .percent()
        case "bpm", "per min": .count().unitDivided(by: .minute())
        case "ms": .secondUnit(with: .milli)
        case "min": .minute()
        case "ml": .literUnit(with: .milli)
        case "mg": .gramUnit(with: .milli)
        case "kg": .gramUnit(with: .kilo)
        default: .count()
        }
    }

    /// True for the record keys this kind writes, so taking a reading back never touches another kind's.
    func owns(_ k: String) -> Bool { key.hasSuffix(".") ? k.hasPrefix(key) : k == key }
}
