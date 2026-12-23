import QtQuick 2.12
import "."

Page {
    id: page
    property var d: null
    title: qsTr("Signals")
    function reload() { window.ask("signals", {}, function(x) { if (!page) return; d = x }) }
    T { visible: page.d && page.d.signals.length === 0; width: parent.width; soft: true; text: qsTr("None yet") }
    Repeater { model: page.d ? page.d.signals : []; Toggle { text: modelData.label; under: qsTr("%1 days").arg(modelData.days); on: modelData.on; onClicked: window.change("select", { key: modelData.key, on: !modelData.on }) } }
    Section { text: qsTr("Sensitive"); about: qsTr("Left out until you turn it on.") }
    Repeater { model: page.d ? page.d.sensitive : []; Toggle { text: modelData.label; on: modelData.on; onClicked: window.change("select", { key: modelData.key, on: !modelData.on }) } }
}
