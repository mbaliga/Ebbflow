import QtQuick 2.12
import "."

Text {
    property real size: 16
    property bool soft: false
    color: soft ? Ui.mid : Ui.ink
    font.pixelSize: Ui.sp(size)
    font.weight: size >= 24 ? Font.Light : Font.Normal
    font.family: "Hyle Grotesk Plus"
    wrapMode: Text.Wrap
    // Set and not bound: the height of a line must not ask for the number of lines while it is worked out.
    onLineCountChanged: lineHeight = lineCount > 1 ? (size >= 24 ? 1.08 : 1.22) : 1
}
