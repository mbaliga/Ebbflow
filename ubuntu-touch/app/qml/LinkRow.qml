import QtQuick 2.12
import "."

// Two things that move together, how much, and how sure.
Press {
    property var l
    width: parent.width; implicitHeight: Math.max(Ui.dp(56), words.implicitHeight + Ui.dp(16)); name: l.aloud
    onClicked: window.push("Link", { a: l.a, b: l.b, lag: l.lag })
    Column { id: words; anchors { left: parent.left; right: mark.left; rightMargin: Ui.dp(14); verticalCenter: parent.verticalCenter }
        T { width: parent.width; text: l.title }
        T { width: parent.width; size: 13; soft: true; text: l.explained ? l.explained : l.word + (l.effect ? "   " + l.effect : "") } }
    Fig { id: mark; anchors { right: parent.right; verticalCenter: parent.verticalCenter } width: Ui.dp(52); height: Ui.dp(13); kind: "strength"; figure: l.explained ? 0 : l.step }
}
