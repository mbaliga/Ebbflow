import QtQuick 2.12
import "."

Page {
    id: page
    root: true
    property var d: null
    title: qsTr("Habits")
    function reload() { window.ask("habits", {}, function(x) { if (!page) return; d = x }) }
    function log(h, args) { args.key = h.key; window.change("log", args, function(r) { if (h.how !== "done" || args.day) window.say(args.day ? Qt.formatDate(new Date(args.day + "T12:00:00"), "ddd d MMM") : h.label, qsTr("Undo"), function() { window.change("unlog", { id: r.id }) }) }) }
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
                    T { visible: habit.h.how === "amount"; anchors.verticalCenter: parent.verticalCenter; rightPadding: Ui.dp(8); text: habit.h.text; soft: true }
                    Press { visible: habit.h.how !== "scale" && habit.h.how !== "automatic"; width: Ui.dp(50); height: Ui.dp(50); checkable: habit.h.how === "done"; on: habit.h.value > 0; name: habit.h.how === "amount" ? qsTr("%1, add %2").arg(habit.h.label).arg(habit.h.stepText) : habit.h.label
                        onClicked: habit.h.how === "done" && habit.h.last ? window.change("unlog", { id: habit.h.last }) : page.log(habit.h, { value: habit.h.step })
                        Fig { anchors.centerIn: parent; width: Ui.dp(42); height: width; kind: "cell"; extra: index; figure: habit.h.how === "done" ? (habit.h.value > 0 ? 1 : 0) : 0 }
                        T { visible: habit.h.how === "amount"; anchors.centerIn: parent; text: "+"; size: 20; color: Ui.accent; lineHeight: 1 } }
                    Repeater { model: habit.h.how === "scale" ? 5 : 0; Press { width: Ui.dp(30); height: Ui.dp(50); checkable: true; on: habit.h.known && Math.round(habit.h.value) === index + 1; name: habit.h.label + " " + (index + 1); onClicked: page.log(habit.h, { value: index + 1, instead: true })
                        Fig { anchors.centerIn: parent; width: Ui.dp(12 + index * 3.5); height: width; kind: "cell"; extra: index; figure: habit.h.known && index < Math.round(habit.h.value) ? 1 : 0 } } } }
            }
            Fig { id: figure; anchors.top: top.bottom; width: Math.min(parent.width, Ui.dp(420)); height: width / 12 * 7 * .62; kind: "grid"; figure: habit.h.grid; extra: habit.h.todayAt; Accessible.name: qsTr("12 weeks of %1").arg(habit.h.label)
                MouseArea { anchors.fill: parent; enabled: habit.h.how !== "scale" && habit.h.how !== "automatic"
                    onClicked: { var i = Math.floor(mouse.x / (width / 12)) * 7 + Math.floor(mouse.y / (height / 7)); if (i >= habit.h.todayAt) return; var t = new Date(window.hello.today + "T12:00:00"); t.setDate(t.getDate() - (habit.h.todayAt - i))
                        if (habit.h.how === "done" && habit.h.grid[i] > 0) return
                        page.log(habit.h, { value: habit.h.step, day: Qt.formatDate(t, "yyyy-MM-dd") }) } } }
        }
    }
}
