import QtQuick 2.12
import "."

Press {
    id: toggle
    property alias text: label.text
    property string under: ""
    checkable: true
    name: text + (under !== "" ? ", " + under : "")
    width: parent.width; implicitHeight: Math.max(Ui.dp(50), words.implicitHeight + Ui.dp(14))
    Column { id: words; anchors { left: parent.left; right: mark.left; rightMargin: Ui.dp(14); verticalCenter: parent.verticalCenter }
        T { id: label; width: parent.width; color: Ui.ink }
        T { width: parent.width; text: toggle.under; size: 13; soft: true; visible: text !== "" } }
    Rectangle { id: mark; anchors { right: parent.right; verticalCenter: parent.verticalCenter } width: Ui.dp(44); height: Ui.dp(26); radius: height / 2; color: toggle.on ? Ui.glow : "transparent"; border { color: toggle.on ? Ui.glow : Ui.mid; width: Ui.dp(1.4) }
        Rectangle { y: Ui.dp(5); x: toggle.on ? parent.width - width - Ui.dp(5) : Ui.dp(5); width: Ui.dp(16); height: width; radius: width / 2; color: toggle.on ? Ui.paper : Ui.mid; Behavior on x { NumberAnimation { duration: 120 } } } }
}
