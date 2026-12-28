import QtQuick 2.12
import "."

// One change, on days picked at random. Nothing is told before the last day.
Page {
    id: page
    property string id: ""
    property var t: null
    title: t ? t.title : ""
    under: t ? t.result : ""
    function reload() { Core.ask("test", { id: id }, function(x, no) { if (!page) return; if (!no) t = x; else if (no !== "gone") window.say(Ui.trouble(no)) }) }
    readonly property bool going: t !== null && t.verdict === "running"
    T { width: parent.width; visible: text !== ""; size: 40; text: page.t && page.t.effect ? page.t.effect : "" }
    T { width: parent.width; size: page.t && page.t.effect ? 18 : 28; text: page.t ? page.t.word : "" }
    T { width: parent.width; visible: text !== ""; size: 13; soft: true; text: page.t && page.t.range ? qsTr("Likely %1").arg(page.t.range) : "" }
    Item { width: 1; height: Ui.dp(10) }
    T { width: parent.width; visible: page.t && page.t.today !== undefined; size: 22; text: visible ? (page.t.today ? qsTr("Today: do it") : qsTr("Today: as usual")) : "" }
    // On a day as usual "Did" would read as "did as told", so the change is named.
    function answers(change) { return change ? [{ id: "y", label: qsTr("Did it") }, { id: "n", label: qsTr("Didn’t") }] : [{ id: "y", label: qsTr("Did it anyway") }, { id: "n", label: qsTr("As usual") }] }
    Choice { visible: page.t && page.t.today !== undefined; options: page.answers(page.t && page.t.today === true); value: !page.t || page.t.did === undefined ? "" : page.t.did ? "y" : "n"
        onPicked: window.change("test.did", { id: page.id, did: id === "y" }) }
    // An evening is known the next morning.
    T { width: parent.width; visible: page.t && page.t.late !== undefined; size: 22; topPadding: Ui.dp(14); text: visible ? (page.t.late ? qsTr("Yesterday: do it") : qsTr("Yesterday: as usual")) : "" }
    Choice { visible: page.t && page.t.late !== undefined; options: page.answers(page.t && page.t.late === true); value: ""; onPicked: window.act("test.did", { id: page.id, did: id === "y", day: page.t.lateDay }, qsTr("Yesterday saved")) }
    Section { text: qsTr("Days"); about: qsTr("Full cells: with the change. Drawn at random before the start.") }
    Fig { width: Math.min(parent.width, Ui.dp(420)); height: width / 14 * Math.ceil((page.t ? page.t.plan.length : 14) / 14); kind: "plan"; figure: page.t ? page.t.plan : ""; extra: page.t ? page.t.at : -1; Accessible.name: page.t ? qsTr("%1 days, half with the change").arg(page.t.plan.length) : "" }
    Section { visible: page.t && page.t.with !== undefined; text: page.t ? page.t.result : "" }
    Fig { visible: page.t && page.t.with !== undefined; width: parent.width; height: Ui.dp(210); kind: "columns"; extra: ({}); figure: page.t && page.t["with"] ? [{ label: qsTr("Without"), days: page.t.without.days, box: page.t.without.box }, { label: qsTr("With"), days: page.t["with"].days, box: page.t["with"].box }] : []; Accessible.name: qsTr("Days without and with the change") }
    T { width: parent.width; visible: text !== ""; size: 14; soft: true; topPadding: Ui.dp(8); text: page.t && page.t.kept ? page.t.kept : "" }
    T { width: parent.width; visible: page.going && text !== ""; size: 14; soft: true; topPadding: Ui.dp(8); text: page.t && page.t.ready ? qsTr("Result: %1").arg(page.t.ready) : "" }
    Item { width: 1; height: Ui.dp(14) }
    Word { quiet: true; text: page.going ? qsTr("Stop the test") : qsTr("Remove"); onClicked: page.going ? window.act("test.stop", { id: page.id }, qsTr("Stopped")) : window.act("test.remove", { id: page.id }, qsTr("Removed"), 1) }
}
