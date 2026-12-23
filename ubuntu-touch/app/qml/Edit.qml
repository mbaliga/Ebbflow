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
    Field { id: field; hint: page.title; onAccepted: keep.clicked() }
    Item { width: 1; height: Ui.dp(16) }
    Row { spacing: Ui.dp(26)
        Word { id: keep; strong: true; text: qsTr("Keep"); enabled: field.text.trim() !== ""; onClicked: { var k = page.key, n = page.title, to = field.text; window.change("rename", { key: k, name: to }, function() { window.pop(); window.say(to, qsTr("Undo"), function() { window.change("rename", { key: k, name: n }) }) }) } }
        Word { quiet: true; text: qsTr("Its own name"); onClicked: window.change("rename", { key: page.key, name: "" }, window.pop) } }
    Item { width: 1; height: Ui.dp(20) }
    Row2 { visible: page.d && page.d.same.length > 0; text: qsTr("Same as"); value: ">"; onClicked: window.choose(qsTr("Same as"), page.d.same, function(id) { var k = page.key; window.change("join", { key: k, to: id }, function() { window.pop(); window.pop(); window.say(qsTr("Joined"), qsTr("Undo"), function() { window.change("join", { key: k }) }) }) }) }
    Repeater { model: page.d ? page.d.joined : []; Row2 { text: modelData.label; under: qsTr("Joined in"); value: qsTr("Split"); onClicked: window.change("join", { key: modelData.id }) } }
    Toggle { visible: page.name === ""; text: qsTr("Shown"); under: qsTr("Off: still recorded"); on: page.d ? !page.d.hidden : true; onClicked: window.change("hide", { key: page.key, on: on }) }
}
