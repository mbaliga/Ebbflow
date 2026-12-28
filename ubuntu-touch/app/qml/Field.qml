import QtQuick 2.12
import "."

Item {
    id: field
    property alias text: input.text
    property alias hint: hintText.text
    property alias secret: field.hidden
    property bool hidden: false
    property alias input: input
    signal accepted
    width: parent.width; height: Ui.dp(54)
    Rectangle { anchors { left: parent.left; right: parent.right; bottom: parent.bottom } height: Ui.dp(input.activeFocus ? 2 : 1); color: input.activeFocus ? Ui.accent : Ui.mid }
    TextInput {
        id: input
        anchors { fill: parent; topMargin: Ui.dp(12) } verticalAlignment: TextInput.AlignVCenter; clip: true
        color: Ui.ink; selectionColor: Ui.accent; selectedTextColor: Ui.paper; font { pixelSize: Ui.sp(18); family: "Hyle Grotesk Plus" }
        echoMode: field.hidden ? TextInput.Password : TextInput.Normal
        inputMethodHints: field.hidden ? Qt.ImhSensitiveData | Qt.ImhNoPredictiveText | Qt.ImhNoAutoUppercase : Qt.ImhNone
        onAccepted: field.accepted(); activeFocusOnTab: true
        Accessible.role: Accessible.EditableText; Accessible.name: hintText.text; Accessible.passwordEdit: field.hidden
    }
    T { id: hintText; anchors { left: parent.left; verticalCenter: input.verticalCenter } visible: input.text === "" ; size: 18; soft: true }
    MouseArea { anchors.fill: parent; enabled: !input.activeFocus; onClicked: input.forceActiveFocus() }
}
