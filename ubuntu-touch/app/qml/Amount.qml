import QtQuick 2.12
import "."

// A number that is read off something, such as a scale.
Page {
    id: page
    property var h: null
    property string day: ""     // empty is today
    title: h ? h.label : ""
    readonly property real v: Number(field.text.trim().replace(",", "."))
    Field { id: field; hint: "kg"; input.inputMethodHints: Qt.ImhFormattedNumbersOnly; onAccepted: if (keep.enabled) keep.clicked(); Component.onCompleted: input.forceActiveFocus() }
    Item { width: 1; height: Ui.dp(16) }
    Word { id: keep; strong: true; text: qsTr("Keep"); enabled: page.v >= 20 && page.v <= 400; onClicked: window.change("log", { key: page.h.key, value: page.v, instead: true, day: page.day }, window.pop) }
}
