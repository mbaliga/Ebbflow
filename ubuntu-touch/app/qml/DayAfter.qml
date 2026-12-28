import QtQuick 2.12
import "."

Press { property var d: null; width: Ui.dp(48); visible: d && !d.isToday; name: qsTr("Day after"); onClicked: window.go(1); onHeld: window.look("9999"); T { anchors.centerIn: parent; text: ">"; size: 22; color: Ui.accent } }
