import QtQuick 2.12
import "."

// Anything that can be pressed: a finger's height at least, a key works too, and a screen reader knows its name.
Item {
    id: press
    property string name: ""
    property bool on: false
    property bool checkable: false
    readonly property bool down: area.pressed
    signal clicked
    signal held
    implicitHeight: Ui.dp(48)
    activeFocusOnTab: enabled
    opacity: enabled ? (area.pressed ? .55 : 1) : .35
    Behavior on opacity { NumberAnimation { duration: 90 } }
    Accessible.role: checkable ? Accessible.CheckBox : Accessible.Button
    Accessible.name: name
    Accessible.checkable: checkable
    Accessible.checked: on
    Accessible.onPressAction: clicked()
    Accessible.onToggleAction: clicked()
    Keys.onReturnPressed: clicked()
    Keys.onSpacePressed: clicked()
    MouseArea { id: area; anchors.fill: parent; onClicked: press.clicked(); onPressAndHold: press.held() }
    Rectangle { anchors { fill: parent; margins: -Ui.dp(2) } radius: Ui.dp(10); color: "transparent"; border { color: Ui.accent; width: Ui.dp(2) } visible: press.activeFocus && press.enabled && window.keys }
}
