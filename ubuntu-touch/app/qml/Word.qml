import QtQuick 2.12
import "."

// A word to press. `strong` is the one thing a screen is for.
Press {
    id: word
    property alias text: label.text
    property bool strong: false
    property bool quiet: false
    property alias size: label.size
    name: text
    implicitWidth: label.implicitWidth + (strong ? Ui.dp(44) : 0)
    Rectangle { visible: word.strong; anchors.centerIn: parent; width: parent.width; height: Ui.dp(46); radius: Ui.dp(16); color: Ui.ink }
    T { id: label; anchors { verticalCenter: parent.verticalCenter; left: parent.left; right: parent.right } wrapMode: Text.NoWrap; elide: Text.ElideRight
        horizontalAlignment: word.strong ? Text.AlignHCenter : Text.AlignLeft; color: word.strong ? Ui.paper : word.quiet ? Ui.mid : Ui.accent; font.weight: Font.Medium }
}
