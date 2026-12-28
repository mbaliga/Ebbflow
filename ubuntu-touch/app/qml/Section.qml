import QtQuick 2.12
import "."

Item {
    property alias text: heading.text
    property string about: ""
    width: parent.width; height: Math.max(Ui.dp(40), heading.implicitHeight)
    Heading { id: heading; anchors.verticalCenter: parent.verticalCenter; width: parent.width - Ui.dp(44) }
    Info { visible: about !== ""; anchors { right: parent.right; rightMargin: -Ui.dp(10); verticalCenter: parent.verticalCenter } title: heading.text; text: about }
}
