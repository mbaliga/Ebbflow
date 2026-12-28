import QtQuick 2.12
import "."

// What a figure means, for whoever asks.
Press {
    property string text: ""
    property string title: ""
    name: qsTr("About %1").arg(title)
    implicitWidth: Ui.dp(40); implicitHeight: Ui.dp(40)
    onClicked: window.tell(title, text)
    Rectangle { anchors.centerIn: parent; width: Ui.dp(19); height: width; radius: width / 2; color: "transparent"; border { color: Ui.mid; width: Ui.dp(1.2) }
        T { anchors.centerIn: parent; text: "i"; size: 12; color: Ui.mid; lineHeight: 1 } }
}
