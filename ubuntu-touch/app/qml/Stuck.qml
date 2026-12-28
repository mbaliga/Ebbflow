import QtQuick 2.12
import "."

// The record can't be opened. Nothing else works without it, so there is only this.
Item {
    Column {
        anchors.verticalCenter: parent.verticalCenter; x: Math.max(Ui.dp(22), (parent.width - Ui.dp(620)) / 2); width: parent.width - 2 * x; spacing: Ui.dp(14)
        T { width: parent.width; text: qsTr("The record didn’t open"); size: 32 }
        T { width: parent.width; text: Ui.trouble(window.stuck); soft: true; bottomPadding: Ui.dp(14) }
        Word { strong: true; text: qsTr("Try again"); onClicked: window.greet() }
        Word { text: qsTr("Save the record’s file"); onClicked: window.ask("raw", {}, function(x) { window.send(x.file) }) }
        Word { visible: window.stuck === "damaged"; quiet: true; text: qsTr("Start over"); onClicked: window.choose(qsTr("The damaged record goes, for good."), [{ id: "yes", label: qsTr("Start over") }, { id: "", label: qsTr("Keep it") }], function(id) { if (id) window.ask("afresh", {}, function() { window.greet() }) }) }
    }
}
