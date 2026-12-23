import QtQuick 2.12
import "."

Page {
    property string key: ""
    property string name: ""
    title: qsTr("Rename")
    Field { id: field; hint: name; onAccepted: keep.clicked(); Component.onCompleted: input.forceActiveFocus() }
    Item { width: 1; height: Ui.dp(16) }
    Row { spacing: Ui.dp(26)
        Word { id: keep; strong: true; text: qsTr("Keep"); enabled: field.text.trim() !== ""; onClicked: window.change("rename", { key: key, name: field.text }, function() { var k = key, n = name; window.pop(); window.say(field.text, qsTr("Undo"), function() { window.change("rename", { key: k, name: n }) }) }) }
        Word { text: qsTr("Its own name"); onClicked: window.change("rename", { key: key, name: "" }, window.pop) } }
}
