import Foundation

/// Values in the reader's own numbers. Words come from the engine's shared labels.
enum Say {
    static func value(_ v: Double, unit: String) -> String {
        switch unit {
        case "min":
            let m = Int(v.rounded())
            return m >= 90 ? "\(m / 60) h \(String(format: "%02d", m % 60))" : "\(m) min"
        case "min_after_midnight":
            let m = ((Int(v.rounded()) % 1440) + 1440) % 1440
            return String(format: "%d:%02d", m / 60, m % 60)
        case "fraction": return v.formatted(.percent.precision(.fractionLength(0)))
        case "count": return v.formatted(.number.precision(.fractionLength(0)))
        case "m": return v >= 1000 ? "\((v / 1000).formatted(.number.precision(.fractionLength(1)))) km" : "\(Int(v.rounded())) m"
        case "ml": return v >= 1000 ? "\((v / 1000).formatted(.number.precision(.fractionLength(0...1)))) L" : "\(Int(v.rounded())) ml"
        case "level": return v.formatted(.number.precision(.fractionLength(0...1)))
        case "days a week": return "\(v.formatted(.number.precision(.fractionLength(0...1)))) a week"
        case "kg": return "\(v.formatted(.number.precision(.fractionLength(1)))) kg"
        default: return "\(v.formatted(.number.precision(.fractionLength(0)))) \(unit)"
        }
    }

    static func spoken(_ v: Double, unit: String) -> String {
        guard unit == "min" else { return unit == "bpm" ? "\(Int(v.rounded())) beats a minute" : value(v, unit: unit) }
        let m = Int(v.rounded())
        return m >= 60 ? "\(m / 60) hours \(m % 60) minutes" : "\(m) minutes"
    }
}
