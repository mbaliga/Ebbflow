import QtQuick 2.12
import "."

Page {
    property string day: ""
    title: qsTr("Kind of day")
    Field { id: name; hint: qsTr("Name"); onAccepted: if (keep.enabled) keep.clicked(); Component.onCompleted: input.forceActiveFocus() }
    Item { width: 1; height: Ui.dp(16) }
    Word { id: keep; strong: true; text: qsTr("Keep"); enabled: name.text.trim() !== ""; onClicked: window.change("mark", { label: name.text, from: day }, window.pop) }
}
