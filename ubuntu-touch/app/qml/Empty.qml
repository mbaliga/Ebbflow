import QtQuick 2.12
import "."

Column {
    width: parent.width; topPadding: Ui.dp(90)
    T { width: parent.width; text: "Ebbflow"; size: 17; soft: true }
    T { width: parent.width; text: qsTr("Find your rhythm"); size: 38 }
    Item { width: 1; height: Ui.dp(44) }
    Word { strong: true; text: qsTr("Open a file"); size: 18; onClicked: window.push("Files", {}) }
    Item { width: 1; height: Ui.dp(12) }
    Word { text: qsTr("See a sample"); onClicked: window.change("sample", { on: true }) }
}
