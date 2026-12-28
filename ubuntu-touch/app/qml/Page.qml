import QtQuick 2.12
import "."

// A screen: a title, what is under it, and nothing around it.
Item {
    id: page
    property string title: ""
    property string under: ""
    property bool root: false
    property bool plain: false // the title is left to the ear, and `lead` stands in its place
    property alias lead: names.data
    readonly property real above: column.y
    property alias actions: actionRow.data
    default property alias content: column.data
    property alias flick: flick
    property alias spacing: column.spacing
    readonly property real side: Math.max(Ui.dp(22), (width - Ui.dp(620)) / 2)
    signal back
    function reload() {}

    Rectangle { anchors.fill: parent; color: Ui.paper }
    Flickable {
        id: flick
        anchors.fill: parent
        contentHeight: column.height + column.y + Ui.dp(48)
        boundsBehavior: Flickable.DragOverBounds
        clip: true
        Column { id: column; x: page.side; y: head.height + Ui.dp(6); width: page.width - 2 * page.side; spacing: Ui.dp(6) }
        Item {
            id: head
            x: page.side; width: page.width - 2 * page.side; height: visible ? page.plain ? names.implicitHeight + Ui.dp(10) : Math.max(Ui.dp(72), names.implicitHeight + Ui.dp(26)) : Ui.dp(12)
            visible: page.title !== ""
            Press { id: backer; visible: !page.root; width: visible ? Ui.dp(40) : 0; height: Ui.dp(48); anchors { left: parent.left; leftMargin: page.root ? 0 : -Ui.dp(12); top: names.top; topMargin: ((page.plain ? Ui.dp(48) : big.height) - height) / 2 } name: qsTr("Back"); onClicked: page.back()
                T { anchors.centerIn: parent; text: "<"; size: 22; color: Ui.accent } }
            Column { id: names; anchors { left: backer.right; right: actionRow.left; rightMargin: Ui.dp(8); bottom: parent.bottom; bottomMargin: page.plain ? 0 : Ui.dp(8) }
                T { id: big; width: parent.width; visible: !page.plain; text: page.title; size: page.root ? 30 : 26; Accessible.role: Accessible.Heading; Accessible.name: text; maximumLineCount: 2; elide: Text.ElideRight }
                T { width: head.width - backer.width; text: page.under; size: 14; soft: true; visible: text !== "" } }
            Press { id: gear; visible: page.root; width: visible ? Ui.dp(48) : 0; anchors { right: parent.right; rightMargin: -Ui.dp(12); top: names.top; topMargin: ((page.plain ? Ui.dp(48) : big.height) - height) / 2 } name: qsTr("Settings"); onClicked: window.push("Settings", {})
                Column { anchors.centerIn: parent; spacing: Ui.dp(5); Repeater { model: 2; Rectangle { width: Ui.dp(index ? 13 : 20); height: Ui.dp(1.8); radius: height; color: Ui.accent } } } }
            Row { id: actionRow; anchors { right: gear.left; rightMargin: page.root ? 0 : -Ui.dp(6); top: names.top; topMargin: ((page.plain ? Ui.dp(48) : big.height) - height) / 2 } }
        }
    }
}
