import QtQuick 2.12
import "."

Page {
    id: page
    root: true
    property var d: null
    property bool sources: false
    property string month: ""    // empty: now
    property string main: ""     // empty: what is joined to most
    property bool lit: false     // what each stream does, and a list of it
    property var turn: ({})      // which of the streams that don't all fit
    property bool finding: false
    property bool all: false
    property bool more: false
    title: qsTr("Graph")
    plain: d !== null && !bare && d.hasSources === true
    lead: Choice { visible: page.plain; Accessible.name: page.title; options: [{ id: "links", label: qsTr("Signals") }, { id: "sources", label: qsTr("Devices") }]; value: page.sources ? "sources" : "links"; onPicked: { page.sources = id === "sources"; page.month = ""; page.pick("") } }
    // On a narrow phone, or in a low window, the words need more of the width, as large text does: fewer streams.
    readonly property real type: Math.min(Ui.type * (width > Ui.dp(700) && height < Ui.dp(800) ? 1.25 : 1) * Math.pow(Math.max(1, Ui.dp(400) / Math.max(width, Ui.dp(300))), 2), 1.5)
    onTypeChanged: if (d) reload()
    property int asked: 0
    function reload() {
        var n = ++asked, args = { sources: sources, month: month || undefined, main: main || undefined, lit: lit, type: String(type) }
        for (var k in turn) args["turn." + k] = String(turn[k])
        window.ask("graph", args, function(x) { if (!page || n !== page.asked) return; if (page.sources && !x.main) { page.sources = false; return page.go("") } if (page.main && (!x.main || x.main.id !== page.main)) { page.main = ""; page.lit = false }; page.d = x })
    }
    readonly property real edge: Math.min(side, Ui.dp(18))
    readonly property bool bare: d !== null && !d.main
    readonly property var one: d && d.main && (lit || sources) ? d.main : null
    /// Goes to a thing, or with nothing back to where the graph opens. `from` says where the picture comes from.
    function go(id, from) { map.way = from || [0, 0]; main = id; lit = id !== ""; turn = ({}); all = false; more = false; reload() }
    function pick(id) { go(id) }
    function step(by) { var at = d.names.map(function(n) { return n.id }).indexOf(d.main.id) + by; if (at >= 0 && at < d.names.length) go(d.names[at].id, [by, 0]) }
    function open(n) {
        var id = n.id.replace(/^[a-z]+:/, "")
        if (n.kind === "source") window.push("Sources", {})
        else if (n.kind === "test") window.push("Test", { id: id }); else if (n.id.indexOf("habit:") === 0) window.home(2); else if (n.kind !== "event" && n.kind !== "context") window.push(sources ? "Measure" : "Signal", { key: n.id })
    }
    function opens(n) { return ["event", "context"].indexOf(n.kind) < 0 && (!sources || n.kind === "source" || n.ruled) }
    actions: [
        Press { visible: page.d !== null && !page.bare; width: Ui.dp(48); name: qsTr("Find"); onClicked: { page.finding = !page.finding; if (page.finding) find.input.forceActiveFocus(); else find.text = "" }
            Item { anchors.centerIn: parent; width: Ui.dp(20); height: width; Rectangle { width: Ui.dp(14); height: width; radius: width / 2; color: "transparent"; border { color: Ui.accent; width: Ui.dp(1.8) } } Rectangle { x: Ui.dp(11); y: Ui.dp(14); width: Ui.dp(8); height: Ui.dp(1.8); radius: height; rotation: 45; color: Ui.accent } } }
    ]
    Field { id: find; visible: page.finding; hint: qsTr("Find") }
    Repeater { model: page.finding && page.d && find.text.trim() ? page.d.nodes.filter(function(n) { return n.label.toLowerCase().indexOf(find.text.trim().toLowerCase()) >= 0 }).slice(0, 5) : []; Row2 { text: modelData.label; onClicked: { page.finding = false; find.text = ""; page.go(modelData.id) } } }
    Strip { visible: page.d && !page.bare; width: parent.width + page.edge; options: page.d && page.d.names || []; value: page.d && page.d.main ? page.d.main.id : ""; onPicked: page.go(id, [0, 0]) }
    Item {
        id: bed
        visible: page.d && !page.bare; width: parent.width; height: map.height
        // All of it stands on the first screen, with the months: a little flatter where the phone is short. Large text scrolls.
        readonly property real room: page.height - page.above - y - (months.visible ? months.height + page.spacing : 0) - Ui.dp(4)
        RiverMap {
            id: map
            readonly property real fits: river ? bed.room / (width * river.tall) : 1
            flat: Ui.type < 1.2 ? Math.max(.6, Math.min(1, fits)) : 1
            // Out to the edges of a phone; on a large screen no taller than the window.
            readonly property real wide: parent.width + 2 * page.edge
            width: page.width > Ui.dp(700) && page.d && page.d.river ? Math.min(wide, Math.max(Ui.dp(420), page.height * .8 / page.d.river.tall)) : wide; x: (parent.width - width) / 2
            river: page.d && page.d.river || null; lit: page.lit
            onStream: { if (s.more) { var t = {}; for (var k in page.turn) t[k] = page.turn[k]; t[s.run] = (t[s.run] || 0) + 1; page.turn = t; page.reload() } else page.go(s.id, s.run === "in" ? [0, -1] : s.run === "out" ? [0, 1] : [1, 0]) }
            onBand: { way = [0, 0]; page.main = page.d.main.id; page.lit = !page.lit; page.reload() }
            onSwipe: page.step(by)
        }
    }
    T { visible: page.d && !page.bare && page.d.river.streams.length === 0; width: parent.width; soft: true; text: !page.d ? "" : page.sources ? qsTr("Told by one source.") : page.month !== "" ? qsTr("No links then.") : page.d.anyLinks ? qsTr("Nothing joined to it yet.") : qsTr("No links yet. They take a few weeks.") }
    Choice { id: months; visible: page.d !== null && page.d.months.length > 1; options: page.d ? page.d.months.slice(0, 6) : []; value: page.month; onPicked: { page.month = id; map.way = [0, 0]; page.reload() } }
    T { visible: page.bare; text: "–"; size: 32; soft: true; topPadding: Ui.dp(20) }

    // What the main thing is, and everything joined to it.
    Row2 { visible: page.one !== null; text: page.one ? page.one.label : ""; value: page.one && page.opens(page.one) ? ">" : ""; enabled: value !== ""; opacity: down ? .55 : 1; onClicked: page.open(page.one) }
    Repeater { model: page.one ? page.d.joined : []; Loader { width: parent.width; sourceComponent: modelData.link ? linked : named; onLoaded: item.j = modelData } }
    Component { id: linked; LinkRow { property var j; l: j ? j.link : modelData0; readonly property var modelData0: ({ a: "", b: "", lag: 0, title: "", word: "", aloud: "", step: 0 }) } }
    Component { id: named; Row2 { property var j; enabled: false; opacity: 1; text: j ? j.label : ""; under: j ? j.word : "" } }
    Repeater { model: page.one && page.more ? page.d.parts : []; LinkRow { l: modelData } }
    Word { visible: page.one !== null && page.d.parts.length > 0; text: page.more ? qsTr("Less") : !page.one ? "" : qsTr("%1 more").arg(page.d.parts.length); onClicked: page.more = !page.more }

    readonly property var links: d && d.links || []
    readonly property int few: Math.min(6, d && d.sure || links.length)
    Section { visible: page.links.length > 0; text: page.one ? qsTr("Other links") : qsTr("Links"); about: qsTr("What comes first runs in from above, what follows runs out below. Beside it: the same day. The further the ink reaches, the surer.") }
    Repeater { model: page.all ? page.links : page.links.slice(0, page.few); LinkRow { l: modelData } }
    Word { visible: page.links.length > page.few; text: page.all ? qsTr("Less") : qsTr("All %1").arg(page.links.length); onClicked: page.all = !page.all }
    readonly property var rest: d && !lit && !sources ? d : null
    Section { visible: page.rest !== null && (page.rest.explained || []).length > 0; text: qsTr("Explained") }
    Repeater { model: page.rest && page.rest.explained || []; LinkRow { l: modelData } }
    readonly property var aside: d && !sources && d.aside || []
    Section { visible: page.aside.length > 0; text: qsTr("Put away") }
    Repeater { model: page.aside; Row2 { text: modelData.aLabel + " · " + modelData.bLabel; value: qsTr("Bring back"); onClicked: window.change("word", { a: modelData.a, b: modelData.b }) } }
    Section { visible: page.sources && page.d && (page.d.others || []).length > 0; text: qsTr("Others") }
    Repeater { model: page.sources && page.d && page.d.others || []; Row2 { text: modelData.label; value: modelData.word; onClicked: { page.go(modelData.id); page.flick.contentY = 0 } } }
}
