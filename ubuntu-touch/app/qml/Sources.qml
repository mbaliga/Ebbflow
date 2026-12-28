import QtQuick 2.12
import "."

Page {
    id: page
    property var d: null
    title: qsTr("Devices")
    function reload() { window.ask("sources", {}, function(x) { if (!page) return; if (!d || JSON.stringify(d.rules) !== JSON.stringify(x.rules)) bar.draft = null; d = x }) }
    readonly property var rules: bar.draft || (d ? d.rules : null)
    readonly property var kinds: d && rules ? rules.order.filter(function(k) { return d.devices.some(function(v) { return v.kind === k }) }) : []
    function edit(f) { var r = JSON.parse(JSON.stringify(rules)); f(r); bar.draft = JSON.stringify(r) === JSON.stringify(d.rules) ? null : r }
    // One main device of each kind: a main phone says nothing about which of two watches leads.
    function isMain(id) { return rules.main === id || (rules.mains || []).indexOf(id) >= 0 }
    function runs(id) { return !!rules && rules.activities.any === id }
    function lead(r, device, on) {
        var peers = d.devices.filter(function(v) { return v.kind === device.kind }).map(function(v) { return v.id })
        var others = (r.mains || []).concat(r.main ? [r.main] : []).filter(function(id, i, all) { return peers.indexOf(id) < 0 && all.indexOf(id) === i })
        r.main = on ? device.id : others.length ? others.pop() : null; r.mains = others
    }
    function up(k) { edit(function(r) { var o = r.order, before = kinds[kinds.indexOf(k) - 1]; o.splice(o.indexOf(k), 1); o.splice(o.indexOf(before), 0, k) }) }

    T { visible: page.d && page.d.devices.length === 0; width: parent.width; soft: true; text: qsTr("None yet") }
    Section { visible: page.kinds.length > 1; text: qsTr("Who comes first"); about: qsTr("When two record the same time, the first one counts. They are never added up.") }
    Repeater { model: page.kinds.length > 1 ? page.kinds : []
        Item { width: parent.width; height: Ui.dp(50)
            T { anchors.verticalCenter: parent.verticalCenter; text: (index + 1) + "   " + Ui.kind(modelData); size: 18 }
            Press { visible: index > 0; width: Ui.dp(48); anchors { right: parent.right; rightMargin: -Ui.dp(12); verticalCenter: parent.verticalCenter } name: qsTr("Move %1 up").arg(Ui.kind(modelData)); onClicked: page.up(modelData); T { anchors.centerIn: parent; text: "^"; size: 22; color: Ui.accent } } } }
    Toggle { visible: page.kinds.length > 1; text: qsTr("Workouts"); under: qsTr("The device it was started on counts"); on: page.rules ? page.rules.workout_leads : true; onClicked: page.edit(function(r) { r.workout_leads = !r.workout_leads }) }
    RulesBar { id: bar }

    Section { visible: page.d && page.d.devices.length > 0; text: qsTr("Yours"); about: qsTr("The main device settles a tie between two of the same kind.") }
    Repeater { model: page.d ? page.d.devices : []
        Row2 { texture: index; text: modelData.name; under: modelData.measures.filter(function(m) { return m.led >= .05 }).slice(0, 4).map(function(m) { return m.label }).join("  "); value: page.rules && page.isMain(modelData.id) ? qsTr("Main") : page.rules && page.rules.left_out.indexOf(modelData.id) >= 0 ? qsTr("Left out") : page.runs(modelData.id) ? qsTr("Workouts") : ""
            onClicked: { var out = page.rules.left_out.indexOf(modelData.id) >= 0, main = page.isMain(modelData.id); window.choose(modelData.name, [{ id: "main", label: main ? qsTr("Not the main one") : qsTr("Main device") }, { id: "out", label: out ? qsTr("Use it") : qsTr("Leave it out") }, { id: "run", label: page.runs(modelData.id) ? qsTr("Not first in workouts") : qsTr("First in workouts") }, { id: "name", label: qsTr("Rename") }], function(id) {
                if (id === "name") window.push("Edit", { key: modelData.id, name: modelData.name })
                else page.edit(function(r) { if (id === "main") page.lead(r, modelData, !main); if (id === "run") { if (page.runs(modelData.id)) delete r.activities.any; else r.activities = { any: modelData.id } } if (id === "out") r.left_out = out ? r.left_out.filter(function(x) { return x !== modelData.id }) : r.left_out.concat([modelData.id]) }) }) } } }

    Section { visible: page.d && page.d.shared.length > 0; text: qsTr("By signal") }
    Repeater { model: page.d ? page.d.shared : []; Row2 { text: modelData.label; value: { var m = page.rules && page.rules.measures[modelData.key]; return m && (m.first.length || m.overlap === "average" || m.left_out.length) ? qsTr("Own rule") : "" } onClicked: window.push("Measure", { key: modelData.key }) } }

    Section { visible: page.d && page.d.files.length > 0; text: qsTr("Brought in") }
    Repeater { model: page.d ? page.d.files : []; Row2 { text: Ui.source(modelData.src); value: Ui.count(modelData.n); onClicked: window.choose(Ui.source(modelData.src), [{ id: "remove", label: qsTr("Take out") }, { id: "", label: qsTr("Keep") }], function(id) { if (id) window.act("remove", { src: modelData.src }, qsTr("%1 taken out").arg(Ui.source(modelData.src))) }) } }

    Section { visible: page.d && page.d.out.length > 0; text: qsTr("Taken out"); about: qsTr("Not counted. Still on this phone, and in backups.") }
    Repeater { model: page.d ? page.d.out : []; Row2 { text: Ui.source(modelData.src); value: modelData.n ? Ui.count(modelData.n) : ""; onClicked: window.choose(Ui.source(modelData.src), [{ id: "putback", label: modelData.n ? qsTr("Put back") : qsTr("Count again") }].concat(modelData.n ? [{ id: "forget", label: qsTr("Delete for good") }] : []), function(id) { window.change(id, { src: modelData.src }) }) } }
}
