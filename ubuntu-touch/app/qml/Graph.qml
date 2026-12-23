import QtQuick 2.12
import "."

Page {
    id: page
    root: true
    property var d: null
    property bool sources: false
    property string month: ""    // empty: now
    property bool finding: false
    property bool all: false
    title: qsTr("Graph")
    function reload() { window.ask("graph", { sources: sources, month: month || undefined }, function(x) { if (!page) return; d = x; if (!x.nodes.some(function(n) { return n.id === tissue.chosen })) tissue.chosen = "" }) }
    readonly property bool bare: d !== null && d.nodes.length < 3
    readonly property var one: d ? d.nodes.filter(function(n) { return n.id === tissue.chosen })[0] || null : null
    readonly property var links: d ? d.links.filter(function(e) { return one === null || e.a === one.id || e.b === one.id }) : []
    // What else hangs on the chosen cell.
    readonly property var joins: d && one ? d.edges.filter(function(e) { return (e.a === one.id || e.b === one.id) && !links.some(function(l) { return l.a === e.a && l.b === e.b }) }).map(function(e) { var first = e.a === one.id, o = first ? e.b : e.a; return { word: first ? e.word : e.back, label: d.nodes.filter(function(n) { return n.id === o })[0].label } }) : []
    function pick(id) { tissue.chosen = id }
    function open(n) {
        var id = n.id.replace(/^[a-z]+:/, "")
        if (n.kind === "source" || n.kind === "rule") window.push(n.kind === "rule" ? "Measure" : "Sources", n.kind === "rule" ? { key: id } : {})
        else if (n.kind === "test") window.push("Test", { id: id }); else if (n.id.indexOf("habit:") === 0) window.home(2); else if (n.kind !== "event" && n.kind !== "context") window.push("Signal", { key: n.id })
    }
    actions: [
        Press { visible: page.d && !page.bare; width: Ui.dp(48); name: qsTr("Find"); onClicked: { page.finding = !page.finding; if (page.finding) find.input.forceActiveFocus(); else find.text = "" }
            Item { anchors.centerIn: parent; width: Ui.dp(20); height: width; Rectangle { width: Ui.dp(14); height: width; radius: width / 2; color: "transparent"; border { color: Ui.accent; width: Ui.dp(1.8) } } Rectangle { x: Ui.dp(11); y: Ui.dp(14); width: Ui.dp(8); height: Ui.dp(1.8); radius: height; rotation: 45; color: Ui.accent } } }
    ]
    Field { id: find; visible: page.finding; hint: qsTr("Find"); onTextChanged: { var t = text.trim().toLowerCase(); if (!t || !page.d) return; var n = page.d.nodes.filter(function(n) { return n.label.toLowerCase().indexOf(t) >= 0 })[0]; tissue.chosen = n ? n.id : "" } }
    Choice { visible: page.d && !page.bare && page.d.hasSources; options: [{ id: "links", label: qsTr("Signals") }, { id: "sources", label: qsTr("Devices") }]; value: page.sources ? "sources" : "links"; onPicked: { page.sources = id === "sources"; page.month = ""; tissue.chosen = ""; page.reload() } }
    Fig {
        id: tissue
        visible: page.d && !page.bare; width: parent.width; height: page.d ? width * page.d.tall * (1 + (Ui.type - 1) * .5) : 0; kind: "graph"; figure: page.d
        Accessible.name: page.d ? qsTr("Graph, %1 things, %2 links").arg(page.d.nodes.length).arg(page.d.edges.filter(function(e) { return e.link }).length) : ""
        MouseArea { anchors.fill: parent; onClicked: { var id = tissue.hit(mouse.x, mouse.y); tissue.chosen = id === tissue.chosen ? "" : id } }
    }
    Choice { visible: page.d && page.d.months.length > 1; options: page.d ? page.d.months.slice(0, 6) : []; value: page.month; onPicked: { page.month = id; page.reload() } }
    T { visible: page.bare; text: "–"; size: 32; soft: true; topPadding: Ui.dp(20) }
    Row2 { visible: page.one !== null; text: page.one ? page.one.label : ""; value: page.one && ["event", "context"].indexOf(page.one.kind) < 0 ? ">" : ""; onClicked: page.open(page.one) }
    Section { visible: page.links.length > 0; text: qsTr("Links"); about: qsTr("Two things that move together. Cells filled: how sure. Open one to test it.") }
    Repeater { model: page.all ? page.links : page.links.slice(0, 8); LinkRow { l: modelData } }
    Word { visible: page.links.length > 8; text: page.all ? qsTr("Less") : qsTr("More"); onClicked: page.all = !page.all }
    Repeater { model: page.joins; Row2 { enabled: false; opacity: 1; text: modelData.label; value: modelData.word } }
    T { visible: page.d && !page.sources && page.month === "" && page.links.length === 0 && page.one === null; width: parent.width; topPadding: Ui.dp(14); soft: true; text: !page.d ? "" : page.d.days < page.d.needs ? qsTr("Links: %1 of %2 days").arg(page.d.days).arg(page.d.needs) : qsTr("No links") }
    Section { visible: page.one === null && page.d && page.d.explained.length > 0; text: qsTr("Explained") }
    Repeater { model: page.one === null && page.d ? page.d.explained : []; LinkRow { l: modelData } }
    Section { visible: page.one === null && page.d && page.d.aside.length > 0; text: qsTr("Set aside") }
    Repeater { model: page.one === null && page.d ? page.d.aside : []; Row2 { text: modelData.aLabel + " · " + modelData.bLabel; value: qsTr("Bring back"); onClicked: window.change("word", { a: modelData.a, b: modelData.b }) } }
}
