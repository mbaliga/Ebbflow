import QtQuick 2.12
import "."

Page {
    id: page
    property var d: null
    title: qsTr("Signals")
    function reload() { window.ask("signals", {}, function(x) { if (!page) return; d = x }) }
    T { visible: page.d && page.d.signals.length === 0; width: parent.width; soft: true; text: qsTr("None yet") }
    Repeater { model: page.d ? page.d.signals : []; Toggle { text: modelData.label; under: Ui.days(modelData.days); on: modelData.on; onClicked: window.change("select", { key: modelData.key, on: !modelData.on }) } }
    Section { text: qsTr("Sensitive"); about: qsTr("Off: not kept, not shown, not in backups or exports.") }
    Repeater { model: page.d ? page.d.sensitive : []; Toggle { text: modelData.label; under: modelData.held ? Ui.readings(modelData.held) : ""; on: modelData.on; onClicked: page.sensitive(modelData) } }
    // Turning one off deletes what it holds, so that is asked first.
    function sensitive(m) {
        if (!m.on || !(m.held || m.used)) return window.change("select", { key: m.key, on: !m.on })
        window.choose(m.label, [{ id: "off", label: qsTr("Turn off and delete"), value: m.held ? Ui.readings(m.held) : "" }, { id: "", label: qsTr("Leave on") }], function(id) { if (id) window.change("select", { key: m.key, on: false }) })
    }
}
