import QtQuick 2.12
import "."

// One of a few words, set apart by space.
Flow {
    id: choice
    property var options: [] // [{id, label}]
    property string value: ""
    signal picked(string id)
    width: parent.width
    Repeater {
        model: choice.options
        Press { width: t.implicitWidth + Ui.dp(22); name: modelData.label; on: modelData.id === choice.value; checkable: true; onClicked: choice.picked(modelData.id)
            T { id: t; anchors.verticalCenter: parent.verticalCenter; text: modelData.label; color: parent.on ? Ui.ink : Ui.mid; font.weight: parent.on ? Font.Medium : Font.Normal }
            Rectangle { visible: parent.on; anchors { left: t.left; right: t.right; top: t.bottom; topMargin: Ui.dp(2) } height: Ui.dp(2); radius: height; color: Ui.glow } }
    }
}
