import SwiftUI

/// Asks the engine for a picture, keeps the last one while a new one is made, and asks again whenever the record changed.
/// What a screen asks for beside it has to be read in the screen's own body too: read only in here, SwiftUI doesn't notice when it arrives first.
struct Asking<T: Decodable & Sendable, Key: Hashable, Content: View>: View {
    @Environment(AppModel.self) private var model
    let key: Key
    let read: @Sendable (Book) -> String?
    @ViewBuilder let content: (T) -> Content
    @State private var picture: T?

    init(_ key: Key, _ read: @escaping @Sendable (Book) -> String?, @ViewBuilder content: @escaping (T) -> Content) { self.key = key; self.read = read; self.content = content }

    private struct When: Hashable { var key: Key, turn: Int }

    var body: some View {
        ZStack(alignment: .top) {
            if let picture { content(picture) } else { ProgressView().frame(maxWidth: .infinity).padding(.vertical, 120) }
        }
        .task(id: When(key: key, turn: model.turn)) {
            guard model.ready else { return }
            if let p: T = await model.ask(read) { picture = p }
        }
    }
}

/// A quiet section name. No boxes: space does the separating.
struct Section2<Content: View>: View {
    let title: String
    var info: String?
    @ViewBuilder let content: () -> Content
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 0) {
                Text(title).font(.subheadline).foregroundStyle(Look.mid).accessibilityAddTraits(.isHeader)
                if let info { Info(title, info) }
            }
            content()
        }
    }
}

/// A room with nothing in it yet: its drawing, faint, and the one thing that fixes it.
struct Empty: View {
    let symbol: String
    let button: String
    var note: String?
    let action: () -> Void
    var body: some View {
        VStack(spacing: 26) {
            Image(systemName: symbol).font(.system(size: 88, weight: .ultraLight)).foregroundStyle(Look.ink.opacity(0.22)).accessibilityHidden(true)
            if let note { Text(note).foregroundStyle(Look.mid).multilineTextAlignment(.center) }
            Button(button, action: action).buttonStyle(.borderedProminent).controlSize(.large).tint(Look.button)
        }
        .frame(maxWidth: .infinity).padding(.vertical, 90)
    }
}

/// An explanation that is there when asked for and out of the way otherwise.
struct Info: View {
    let title: String, text: String
    @State private var open = false
    init(_ title: String, _ text: String) { self.title = title; self.text = text }
    var body: some View {
        Button { open = true } label: { Image(systemName: "info.circle").font(.footnote).foregroundStyle(Look.mid).frame(width: 44, height: 44).contentShape(Rectangle()) }
            .buttonStyle(.plain).padding(.vertical, -14)
            .accessibilityLabel("About \(title)")
            .popover(isPresented: $open) {
                Text(text).font(.footnote).fixedSize(horizontal: false, vertical: true).padding(16).frame(maxWidth: 280, alignment: .leading).presentationCompactAdaptation(.popover)
            }
    }
}

/// A picture to press, a finger wide, with a name for those who hear it.
struct IconButton: View {
    let name: String, symbol: String, action: () -> Void
    init(_ name: String, _ symbol: String, action: @escaping () -> Void) { self.name = name; self.symbol = symbol; self.action = action }
    var body: some View {
        Button(action: action) { Image(systemName: symbol).frame(width: 44, height: 44).contentShape(Rectangle()) }.accessibilityLabel(name)
    }
}

extension String {
    /// The engine writes its arrows in plain letters.
    var arrows: String { replacingOccurrences(of: " > ", with: " → ") }
}

extension View {
    /// Under a half sheet the screen behind would show through the words.
    func halfSheet(_ detents: Set<PresentationDetent> = [.medium, .large]) -> some View { presentationDetents(detents).presentationBackground(Color(uiColor: .systemGroupedBackground)) }
}

/// How sure: four rungs, filled as far as a link has climbed.
struct Rungs: View {
    let step: Step
    var body: some View {
        HStack(alignment: .bottom, spacing: 2.5) {
            ForEach(1..<5) { i in RoundedRectangle(cornerRadius: 1.5).fill(i <= step.rungs ? Look.ink : Look.faint).frame(width: 4, height: 6 + CGFloat(i) * 3) }
        }
        .accessibilityHidden(true)
    }
}

struct LinkLine: View {
    let link: LinkView
    @Environment(\.dynamicTypeSize) private var type
    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text(link.title.arrows).fixedSize(horizontal: false, vertical: true)
                Text(link.word).font(.footnote).foregroundStyle(Look.mid)
            }
            Spacer(minLength: 8)
            if let e = link.effect, !type.isAccessibilitySize { Text(e).font(.subheadline).monospacedDigit() }
            Rungs(step: link.step)
        }
        .frame(minHeight: 44).contentShape(Rectangle())
        .accessibilityElement(children: .ignore).accessibilityLabel(link.aloud).accessibilityAddTraits(.isButton)
    }
}

/// For eight seconds after something was logged, hidden, renamed or joined.
struct UndoBar: View {
    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceMotion) private var still
    var body: some View {
        ZStack {
            if let what = model.undoable {
                HStack(spacing: 18) {
                    Text(what).lineLimit(1)
                    Button("Undo") { Task { await model.undo() } }.fontWeight(.semibold).foregroundStyle(Look.radium).frame(minHeight: 44)
                }
                .font(.subheadline).foregroundStyle(.white).padding(.horizontal, 20)
                .background(Capsule().fill(Color(white: 0.16)))
                .environment(\.colorScheme, .dark)
                .padding(.bottom, 10)
                .transition(still ? .identity : .opacity)
            }
        }
        .animation(still ? nil : .easeOut(duration: 0.2), value: model.undoable)
    }
}

/// Name on the left, value on the right; one above the other in very large text.
struct Line: View {
    let name: String, value: String
    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline) { Text(name); Spacer(minLength: 12); Text(value).foregroundStyle(Look.mid).monospacedDigit() }
            VStack(alignment: .leading) { Text(name); Text(value).foregroundStyle(Look.mid).monospacedDigit() }.frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .combine)
    }
}
