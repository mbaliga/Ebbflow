import QtQuick 2.12
import "."

Press { property var d: null; width: Ui.dp(48); visible: d && d.earlier; name: qsTr("Day before"); onClicked: window.go(-1); T { anchors.centerIn: parent; text: "<"; size: 22; color: Ui.accent } }
