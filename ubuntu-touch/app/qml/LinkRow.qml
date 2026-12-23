import QtQuick 2.12
import "."

Press {
    property var e
    width: parent.width; implicitHeight: Math.max(Ui.dp(52), words.implicitHeight + Ui.dp(18)); name: Ui.link(e) + ", " + qsTr("%1 of 5").arg(e.strength)
    onClicked: window.push("Link", { a: e.a, b: e.b, lag: e.lag })
    T { id: words; anchors { left: parent.left; right: mark.left; rightMargin: Ui.dp(14); verticalCenter: parent.verticalCenter } text: Ui.link(e) }
    Fig { id: mark; anchors { right: parent.right; verticalCenter: parent.verticalCenter } width: Ui.dp(62); height: Ui.dp(13); kind: "strength"; figure: e.strength }
}
