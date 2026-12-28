import QtQuick 2.12
import "."

Page {
    id: page
    property var d: null
    title: qsTr("Signals")
    function reload() { window.ask("signals", {}, function(x) { if (!page) return; d = x }) }
    T { visible: page.d && page.d.signals.length === 0; width: parent.width; soft: true; text: qsTr("None yet") }
    Repeater { model: page.d ? page.d.signals : []; Toggle { text: modelData.label; under: Ui.days(modelData.days); on: modelData.on; onClicked: window.change("select", { key: modelData.key, on: !modelData.on }) } }
    Section { text: qsTr("Sensitive"); about: qsTr("Off means not read, not asked, not shown.") }
    Repeater { model: page.d ? page.d.sensitive : []
        Column { width: parent.width
            Toggle { text: modelData.label; on: modelData.on; onClicked: window.change("select", { key: modelData.key, on: !modelData.on }) }
            // What was there before stays, hidden, until it is on again or the person deletes it.
            Row2 { visible: modelData.kept !== undefined; text: modelData.kept ? qsTr("%1 kept, hidden").arg(Ui.days(modelData.kept)) : qsTr("Kept, hidden"); value: qsTr("Delete"); onClicked: page.drop(modelData) } } }
    function drop(m) { window.choose(m.label, [{ id: "drop", label: m.kept ? qsTr("Delete %1 for good").arg(Ui.days(m.kept)) : qsTr("Delete for good") }, { id: "", label: qsTr("Keep") }], function(id) { if (id) window.change("drop", { key: m.key }) }) }
}
