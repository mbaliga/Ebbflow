import QtQuick 2.12
import "."

// A signal as the person wants it: its name, what it is joined with, and whether it shows.
Page {
    id: page
    property string key: ""
    property string name: ""     // set for a device, which has only a name to change
    property var d: null
    title: name || (d ? d.label : "")
    function reload() { window.ask("thing", { key: key }, function(x) { if (!page) return; d = x }) }
    Field { id: field; hint: page.title; onAccepted: if (keep.enabled) keep.clicked() }
    Item { width: 1; height: Ui.dp(16) }
    Row { spacing: Ui.dp(26)
        Word { id: keep; strong: true; text: qsTr("Keep"); enabled: field.text.trim() !== ""; onClicked: window.act("rename", { key: page.key, name: field.text }, field.text, 1) }
        Word { quiet: true; text: qsTr("Its own name"); onClicked: window.change("rename", { key: page.key, name: "" }, window.pop) } }
    Item { width: 1; height: Ui.dp(20) }
    Row2 { visible: page.d && page.d.same.length > 0; text: qsTr("Same as"); value: ">"; onClicked: window.choose(qsTr("Same as"), page.d.same, function(id) { window.act("join", { key: page.key, to: id }, qsTr("Joined"), 2) }) }
    Repeater { model: page.d ? page.d.joined : []; Row2 { text: modelData.label; under: qsTr("Joined in"); value: qsTr("Split"); onClicked: window.change("join", { key: modelData.id }) } }
    Toggle { visible: page.name === ""; text: qsTr("Shown"); under: qsTr("Off: still recorded"); on: page.d ? !page.d.hidden : true; onClicked: window.change("hide", { key: page.key, on: on }) }
}
