import QtQuick 2.12
import "."

// More words than fit, one of them lit: they run on past the edge.
Flickable {
    id: strip
    property var options: [] // [{id, label}]
    property string value: ""
    property bool held: false // the keyboard was here when the words changed
    signal picked(string id)
    height: row.height + Ui.dp(8); contentWidth: row.width; flickableDirection: Flickable.HorizontalFlick; boundsBehavior: Flickable.StopAtBounds; clip: true
    function show(i) { contentX = Math.max(0, Math.min(i.x - Ui.dp(22), contentWidth - width)) }
    Behavior on contentX { enabled: !strip.moving; NumberAnimation { duration: 160 } }
    Row {
        id: row; y: Ui.dp(4)
        Repeater {
            model: strip.options
            Press { id: one; width: t.implicitWidth + Ui.dp(22); name: modelData.label; on: modelData.id === strip.value; checkable: true; onClicked: { strip.held = activeFocus; strip.picked(modelData.id) } onActiveFocusChanged: if (activeFocus) strip.show(one); onOnChanged: if (on) strip.show(one); Component.onCompleted: if (on) Qt.callLater(function() { if (!one) return; strip.show(one); if (strip.held) { strip.held = false; one.forceActiveFocus() } })
                T { id: t; anchors.verticalCenter: parent.verticalCenter; wrapMode: Text.NoWrap; text: modelData.label; color: one.on ? Ui.ink : Ui.mid; font.weight: one.on ? Font.Medium : Font.Normal } }
        }
    }
}
