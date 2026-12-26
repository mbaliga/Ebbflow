import QtQuick 2.12
import "."

Page {
    id: page
    root: true
    property var d: null
    title: qsTr("Habits")
    function reload() { window.ask("habits", {}, function(x) { if (!page) return; d = x }) }
    function log(h, args) { args.key = h.key; if (h.how === "done") window.change("log", args); else window.act("log", args, h.label) }
    actions: [ Press { width: Ui.dp(44); name: qsTr("Add a habit"); onClicked: window.push("HabitEdit", {}); T { anchors.centerIn: parent; text: "+"; size: 28; color: Ui.accent } } ]
    T { visible: page.d && page.d.habits.length === 0; width: parent.width; topPadding: Ui.dp(40); size: 24; text: "–" }
    Word { visible: page.d && page.d.habits.length === 0; text: qsTr("Add a habit"); size: 20; onClicked: window.push("HabitEdit", {}) }
    Repeater {
        model: page.d ? page.d.habits : []
        Item {
            id: habit
            readonly property var h: modelData
            width: parent.width; height: top.height + figure.height + Ui.dp(40)
            Item { id: top; width: parent.width; height: Math.max(Ui.dp(58), named.implicitHeight + Ui.dp(10))
                Press { anchors { left: parent.left; right: control.left; rightMargin: Ui.dp(12) } height: parent.height; name: qsTr("Change %1").arg(habit.h.label); onClicked: window.push("HabitEdit", { h: habit.h })
                    Column { id: named; anchors.verticalCenter: parent.verticalCenter; width: parent.width
                        T { width: parent.width; text: habit.h.label; size: 19; elide: Text.ElideRight; maximumLineCount: 1 }
                        T { width: parent.width; size: 13; soft: true; text: habit.h.daysAWeek ? qsTr("%1 of %2 this week").arg(habit.h.week).arg(habit.h.daysAWeek) : habit.h.seen28 > 0 ? qsTr("%1 of %2 days").arg(habit.h.of28).arg(habit.h.seen28) : qsTr("%1 this week").arg(habit.h.week) } } }
                Row { id: control; anchors { right: parent.right; verticalCenter: parent.verticalCenter } spacing: Ui.dp(2)
                    T { visible: habit.h.how === "amount" || (habit.h.how === "scale" && habit.h.known && Ui.type < 1.5); anchors.verticalCenter: parent.verticalCenter; rightPadding: Ui.dp(8); text: habit.h.text; soft: true }
                    Press { visible: habit.h.how !== "scale" && habit.h.how !== "automatic"; width: Ui.dp(50); height: Ui.dp(50); checkable: habit.h.how === "done"; on: habit.h.value > 0; name: habit.h.how === "amount" ? qsTr("%1, add %2").arg(habit.h.label).arg(habit.h.stepText) : habit.h.label
                        onClicked: habit.h.how === "done" && habit.h.last ? window.change("clear", { key: habit.h.key }) : habit.h.key === "weight.kg" ? window.push("Amount", { h: habit.h }) : page.log(habit.h, { value: habit.h.step })
                        Fig { anchors.centerIn: parent; width: Ui.dp(42); height: width; kind: "cell"; extra: index; figure: habit.h.how === "done" ? (habit.h.value > 0 ? 1 : 0) : 0 }
                        T { visible: habit.h.how === "amount"; anchors.centerIn: parent; text: "+"; size: 20; color: Ui.accent; lineHeight: 1 } }
                    Repeater { model: habit.h.how === "scale" ? habit.h.scale : []; Press { width: Ui.dp(34); height: Ui.dp(50); readonly property int v: index + habit.h.lowest; checkable: true; on: habit.h.known && Math.round(habit.h.value) === v; name: habit.h.label + ", " + modelData; onClicked: page.log(habit.h, { value: v, instead: true })
                        Fig { anchors.centerIn: parent; width: Ui.dp(12 + index * 3.5); height: width; kind: "cell"; extra: index; figure: habit.h.known && parent.v <= Math.round(habit.h.value) ? 1 : 0 } } } }
            }
            Fig { id: figure; anchors.top: top.bottom; width: Math.min(parent.width, Ui.dp(420)); height: width / 12 * 7 * .62; kind: "grid"; figure: habit.h.grid; extra: habit.h.todayAt; Accessible.name: qsTr("12 weeks of %1").arg(habit.h.label)
                MouseArea { anchors.fill: parent; enabled: habit.h.how !== "automatic"
                    onClicked: { var i = Math.floor(mouse.x / (width / 12)) * 7 + Math.floor(mouse.y / (height / 7)); if (i >= habit.h.todayAt) return; var t = new Date(window.hello.today + "T12:00:00"); t.setDate(t.getDate() - (habit.h.todayAt - i))
                        window.past(habit.h, Qt.formatDate(t, "yyyy-MM-dd")) } } }
        }
    }
    Section { visible: page.d ? true : false; text: qsTr("Tests"); about: qsTr("One change, on days picked at random. The only way here to call something a likely cause.") }
    Repeater { model: page.d ? page.d.tests : []; Row2 { text: modelData.title; under: modelData.result + "   " + (modelData.effect || ""); value: modelData.today === undefined ? modelData.word : modelData.today ? qsTr("Today: do it") : qsTr("Today: as usual"); onClicked: window.push("Test", { id: modelData.id }) } }
    Word { visible: page.d ? true : false; text: qsTr("New test"); onClicked: window.push("TestNew", {}) }
    Section { visible: page.d && page.d.found.length > 0; text: qsTr("Seen in your days"); about: qsTr("At about the same time, on most such days.") }
    Repeater { model: page.d ? page.d.found.slice(0, 3) : []
        Column { width: parent.width
            Row2 { enabled: false; opacity: 1; text: modelData.label; under: modelData.days + ", " + qsTr("%1 of %2").arg(modelData.seen).arg(modelData.of) }
            Row { spacing: Ui.dp(26); Word { text: qsTr("Keep"); onClicked: window.change("found", { id: modelData.id, keep: true }) } Word { quiet: true; text: qsTr("Not a habit"); onClicked: window.act("found", { id: modelData.id }, qsTr("Not a habit")) } } } }
    Section { visible: page.d && page.d.ended.length > 0; text: qsTr("Stopped") }
    Repeater { model: page.d ? page.d.ended : []; Row2 { text: modelData.label; value: ">"; onClicked: window.choose(modelData.label, [{ id: "again", label: qsTr("Start again") }, { id: "forget", label: qsTr("Delete for good") }], function(id) { if (id === "again") window.act("habit.again", { id: modelData.id }, modelData.label); else window.change("habit.forget", { id: modelData.id }) }) } }
}
