import QtQuick 2.12
import "."

Page {
    id: page
    property var h: null
    property var ready: []
    property string known: ""
    property string how: h ? h.how : "done"
    property int week: h && h.daysAWeek ? h.daysAWeek : 0
    property real step: h ? h.step : 1
    title: h ? h.label : qsTr("New habit")
    onHChanged: if (h) name.text = h.label
    function reload() { window.ask("habits", {}, function(x) { if (!page) return; page.ready = x.ready }) }
    function take(r) { if (known === r.key) { known = ""; name.text = ""; how = "done"; step = 1; return } known = r.key; name.text = r.label; how = r.how; step = r.step }
    Flow { visible: !page.h; width: parent.width; Repeater { model: page.ready; Press { width: t.implicitWidth + Ui.dp(22); name: modelData.label; checkable: true; on: page.known === modelData.key; onClicked: page.take(modelData)
        T { id: t; anchors.verticalCenter: parent.verticalCenter; text: modelData.label; color: parent.on ? Ui.ink : Ui.accent; font.weight: Font.Medium } Rectangle { visible: parent.on; anchors { left: t.left; right: t.right; top: t.bottom; topMargin: Ui.dp(2) } height: Ui.dp(2); color: Ui.glow } } } }
    Field { id: name; hint: qsTr("Or your own"); enabled: page.known === "" }
    Section { visible: !page.h && page.known === ""; text: qsTr("Count") }
    Choice { visible: !page.h && page.known === ""; options: [{ id: "done", label: qsTr("Done or not") }, { id: "amount", label: qsTr("How many") }, { id: "scale", label: qsTr("1 to 5") }]; value: page.how; onPicked: page.how = id }
    Section { visible: page.how !== "scale"; text: qsTr("Days a week") }
    Choice { visible: page.how !== "scale"; options: [{ id: "0", label: qsTr("Any") }].concat([1, 2, 3, 4, 5, 6, 7].map(function(n) { return { id: String(n), label: String(n) } })); value: String(page.week); onPicked: page.week = Number(id) }
    Item { width: 1; height: Ui.dp(22) }
    Row { spacing: Ui.dp(28)
        Word { strong: true; text: qsTr("Keep"); enabled: name.text.trim() !== ""; onClicked: { var a = { label: name.text, how: page.how, step: page.step }; if (page.week) a.daysAWeek = page.week; if (page.h) a.id = page.h.id; else if (page.known) a.key = page.known; window.change("habit", a, window.pop) } }
        Word { visible: page.h !== null; quiet: true; text: qsTr("Stop"); onClicked: window.act("habit.end", { id: page.h.id }, qsTr("%1 stopped").arg(page.h.label), 1) } }
    Item { width: 1; height: Ui.dp(14) }
    Row2 { visible: page.h !== null && page.how !== "automatic"; text: qsTr("Past days"); value: ">"; onClicked: window.push("Past", { h: page.h }) }
}
