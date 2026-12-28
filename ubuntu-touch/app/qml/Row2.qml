import QtQuick 2.12
import "."

// A line that leads somewhere: a name, a value.
Press {
    id: row
    property alias text: label.text
    property alias value: valueText.text
    property string under: ""
    property int texture: -1
    name: text + (value ? ", " + value : "") + (under ? ", " + under : "")
    // Large text or a long name: the value goes under the name.
    readonly property bool stacked: valueText.implicitWidth > 0 && label.implicitWidth + valueText.implicitWidth + swatch.width + Ui.dp(24) > width
    width: parent.width; implicitHeight: Math.max(Ui.dp(50), words.implicitHeight + Ui.dp(16) + (stacked ? valueText.height + Ui.dp(2) : 0))
    Fig { id: swatch; visible: row.texture >= 0; kind: "swatch"; figure: Math.max(0, row.texture); width: visible ? Ui.dp(24) : 0; height: Ui.dp(14); anchors.verticalCenter: parent.verticalCenter }
    Column { id: words; anchors { left: swatch.right; leftMargin: swatch.visible ? Ui.dp(12) : 0; right: row.stacked ? parent.right : valueText.left; rightMargin: row.stacked ? 0 : Ui.dp(12); verticalCenter: parent.verticalCenter; verticalCenterOffset: row.stacked ? -valueText.height / 2 : 0 }
        T { id: label; width: parent.width }
        T { text: row.under; width: parent.width; size: 13; soft: true; visible: text !== "" } }
    T { id: valueText; soft: true; wrapMode: Text.NoWrap; x: row.stacked ? words.x : parent.width - width; y: row.stacked ? words.y + words.height + Ui.dp(2) : (parent.height - height) / 2 }
}
