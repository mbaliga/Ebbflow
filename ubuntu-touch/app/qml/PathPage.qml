import QtQuick 2.12
import "."

// Off a phone there is no chooser: the path is typed, or read.
Page {
    property string path: ""
    title: path ? qsTr("Saved") : qsTr("File")
    T { visible: path !== ""; width: parent.width; text: path; wrapMode: Text.WrapAnywhere }
    Field { id: field; visible: path === ""; hint: qsTr("Path"); onAccepted: go.clicked() }
    Word { id: go; visible: path === ""; strong: true; text: qsTr("Open"); onClicked: { var f = field.text; window.pop(); window.push("Files", { given: f }) } }
}
