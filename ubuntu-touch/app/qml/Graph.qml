import QtQuick 2.12
import "."

Page {
    id: page
    root: true
    property var d: null
    property bool sources: false
    property string month: ""    // empty: now
    property bool finding: false
    title: qsTr("Graph")
    function reload() { window.ask("graph", { sources: sources, month: month || undefined }, function(x) { if (!page) return; d = x; if (!x.nodes.some(function(n) { return n.id === tissue.chosen })) tissue.chosen = "" }) }
    readonly property bool bare: d !== null && d.nodes.length === 0
    readonly property var one: d ? d.nodes.filter(function(n) { return n.id === tissue.chosen })[0] || null : null
    readonly property var links: d ? d.edges.filter(function(e) { return one === null || e.a === one.id || e.b === one.id }) : []
    actions: [
        Press { visible: page.d && !page.bare; width: Ui.dp(48); name: qsTr("Find"); onClicked: { page.finding = !page.finding; if (page.finding) find.input.forceActiveFocus(); else find.text = "" }
            Item { anchors.centerIn: parent; width: Ui.dp(20); height: width; Rectangle { width: Ui.dp(14); height: width; radius: width / 2; color: "transparent"; border { color: Ui.accent; width: Ui.dp(1.8) } } Rectangle { x: Ui.dp(11); y: Ui.dp(14); width: Ui.dp(8); height: Ui.dp(1.8); radius: height; rotation: 45; color: Ui.accent } } }
    ]
    Field { id: find; visible: page.finding; hint: qsTr("Find"); onTextChanged: { var t = text.trim().toLowerCase(); if (!t || !page.d) return; var n = page.d.nodes.filter(function(n) { return n.label.toLowerCase().indexOf(t) >= 0 })[0]; tissue.chosen = n ? n.id : "" } }
    Choice { visible: page.d && !page.bare && page.d.hasSources; options: [{ id: "links", label: qsTr("Signals") }, { id: "sources", label: qsTr("Devices too") }]; value: page.sources ? "sources" : "links"; onPicked: { page.sources = id === "sources"; page.reload() } }
    Fig {
        id: tissue
        visible: page.d && !page.bare; width: parent.width; height: Math.max(Ui.dp(340), page.height - Ui.dp(250)) * (1 + (Ui.type - 1) * .9); kind: "graph"; figure: page.d
        Accessible.name: page.d ? qsTr("Graph, %1 signals, %2 links").arg(page.d.nodes.length).arg(page.d.edges.length) : ""
        MouseArea { anchors.fill: parent; onClicked: { var id = tissue.hit(mouse.x, mouse.y); tissue.chosen = id === tissue.chosen ? "" : id } }
    }
    Choice { visible: page.d && page.d.months.length > 0; options: page.d ? [{ id: "", label: qsTr("Now") }].concat(page.d.months.slice(0, 4)) : []; value: page.month; onPicked: { page.month = id; page.reload() } }
    T { visible: page.bare; text: "–"; size: 32; soft: true; topPadding: Ui.dp(20) }
    Row2 { visible: page.one !== null; text: page.one ? page.one.label : ""; value: ">"; onClicked: page.one.category === "source" ? window.push("Sources", {}) : window.push("Signal", { key: page.one.id }) }
    Section { visible: page.links.length > 0; text: qsTr("Moves together"); about: qsTr("“>” is the next day, “+” the same day, dashes the opposite way. Weekday and season are taken out. A hint, not a cause.") }
    Repeater { model: page.links; LinkRow { e: modelData } }
    T { visible: page.d && page.links.length === 0 && page.one === null; width: parent.width; topPadding: Ui.dp(14); soft: true; text: !page.d ? "" : page.d.days < page.d.needs ? qsTr("Links: %1 of %2 days").arg(page.d.days).arg(page.d.needs) : qsTr("No links") }
    Section { visible: page.one === null && page.d && page.d.aside.length > 0; text: qsTr("Set aside") }
    Repeater { model: page.one === null && page.d ? page.d.aside : []; Row2 { text: modelData.aLabel + "  +  " + modelData.bLabel; value: qsTr("Bring back"); onClicked: window.change("word", { a: modelData.a, b: modelData.b }) } }
}
