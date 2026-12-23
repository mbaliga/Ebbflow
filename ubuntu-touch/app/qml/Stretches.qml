import QtQuick 2.12
import "."

// Who counted which stretch of a day, and the person's own word on it.
Page {
    id: page
    property var line: null
    property var devices: []
    property string day: ""
    title: line ? line.label : ""
    under: line ? line.text : ""
    function clock(f) { var m = Math.round(f * 1440); return Math.floor(m / 60) + ":" + ("0" + m % 60).slice(-2) }
    function name(id) { var d = devices.filter(function(d) { return d.id === id })[0]; return d ? d.name : id }
    function texture(id) { for (var i = 0; i < devices.length; ++i) if (devices[i].id === id) return i; return 0 }
    Repeater { model: page.line ? page.line.stretches : []
        Row2 { text: page.name(modelData.device); texture: page.texture(modelData.device); under: Ui.why(modelData.why); value: page.clock(modelData.from) + " – " + page.clock(modelData.to)
            enabled: page.devices.length > 1
            onClicked: window.choose(value, page.devices.map(function(d) { return { id: d.id, label: d.name } }), function(id) {
                window.ask("sources", {}, function(s) { var r = s.rules; r.stretches = r.stretches.filter(function(x) { return !(x.key === page.line.key && x.from === modelData.at && x.until === modelData.until) }).concat([{ from: modelData.at, until: modelData.until, device: id, key: page.line.key }]); window.change("rules", { rules: r }, window.pop) }) }) } }
    Section { visible: page.line && page.line.others.length > 0; text: qsTr("Same time") }
    Repeater { model: page.line ? page.line.others : []; Row2 { enabled: false; opacity: 1; text: modelData.device; value: modelData.theirs; under: qsTr("%1 used").arg(modelData.ours) } }
    Word { text: qsTr("Always"); onClicked: window.push("Measure", { key: page.line.key }) }
}
