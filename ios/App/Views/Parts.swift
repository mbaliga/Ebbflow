import SwiftUI

/// A quiet section name. No boxes: space does the separating.
struct Label2: View {
    let text: String
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).font(.subheadline).foregroundStyle(Look.mid).accessibilityAddTraits(.isHeader) }
}

struct Empty: View {
    let symbol: String
    let title: String
    var action: (String, () -> Void)?
    var body: some View {
        VStack(spacing: 14) {
            Image(systemName: symbol).font(.system(size: 34, weight: .light)).foregroundStyle(Look.mid).accessibilityHidden(true)
            Text(title).font(.headline)
            if let action { Button(action.0, action: action.1).buttonStyle(.borderedProminent).tint(Look.violet) }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 70)
    }
}

/// Detail that is there when asked for and out of the way otherwise.
struct Info: View {
    let title: String
    let lines: [String]
    @State private var open = false
    var body: some View {
        Button(title, systemImage: "info.circle") { open = true }
            .labelStyle(.iconOnly).foregroundStyle(Look.mid)
            .frame(minWidth: 44, minHeight: 44)
            .popover(isPresented: $open) {
                VStack(alignment: .leading, spacing: 8) { ForEach(lines, id: \.self) { Text($0).font(.footnote).fixedSize(horizontal: false, vertical: true) } }
                    .padding(16).frame(maxWidth: 300, alignment: .leading)
                    .presentationCompactAdaptation(.popover)
            }
    }
}

struct FamilyMark: View {
    let family: Family
    var body: some View { Image(systemName: family.symbol).font(.footnote).foregroundStyle(Look.mid).frame(width: 20).accessibilityHidden(true) }
}

/// "Late phone > Sleep": what came first, an arrow only when there is a night in between.
struct LinkLine: View {
    let link: LinkRow
    var body: some View {
        HStack(spacing: 10) {
            FamilyMark(family: link.aFamily)
            VStack(alignment: .leading, spacing: 4) {
                Text("\(link.aLabel) \(link.nextDay ? "›" : "&") \(link.bLabel)").font(.body)
                HStack(spacing: 6) {
                    Text(link.up ? "together" : "opposite")
                    if link.nextDay { Text("next day") }
                }
                .font(.footnote).foregroundStyle(Look.mid)
            }
            Spacer(minLength: 8)
            Sureness(grade: link.grade)
        }
        .frame(minHeight: 44)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(link.aLabel) and \(link.bLabel)")
        .accessibilityValue("\(link.up ? "Move together" : "Move opposite")\(link.nextDay ? ", next day" : ""). \(Sureness.words[link.grade])")
    }
}

/// How sure: five steps, filled as far as the evidence goes.
struct Sureness: View {
    static let words = ["Recorded", "Moves together", "Holds up", "Predicts", "Suggests an effect", "Likely cause"]
    let grade: Int
    var body: some View {
        HStack(alignment: .bottom, spacing: 2.5) {
            ForEach(1..<6) { i in
                RoundedRectangle(cornerRadius: 1.5).fill(i <= grade ? Look.ink : Look.faint).frame(width: 4, height: 5 + CGFloat(i) * 2.6)
            }
        }
        .accessibilityElement().accessibilityLabel(Self.words[min(max(grade, 0), 5)])
    }
}
