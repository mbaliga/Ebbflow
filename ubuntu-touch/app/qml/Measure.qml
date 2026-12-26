import QtQuick 2.12
import "."

// One signal's own rule.
Page {
    id: page
    property string key: ""
    property var d: null
    readonly property string group: key.indexOf("sleep.") === 0 ? "sleep.minutes" : key.indexOf("exercise.") === 0 ? "exercise.minutes" : key
    readonly property var one: d ? d.shared.filter(function(s) { return s.key === group })[0] || null : null
    readonly property var rules: bar.draft || (d ? d.rules : null)
    readonly property var rule: rules && rules.measures[group] ? rules.measures[group] : ({ first: [], overlap: "lead", left_out: [] })
    title: one ? one.label : qsTr("One device")
    function reload() { window.ask("sources", {}, function(x) { if (!page) return; if (!d || JSON.stringify(d.rules) !== JSON.stringify(x.rules)) bar.draft = null; d = x }) }
    function edit(f) { var r = JSON.parse(JSON.stringify(rules)), m = r.measures[group] || { first: [], overlap: "lead", left_out: [] }; if (m.overlap === "both") m.overlap = "lead"; f(m); if (!m.first.length && m.overlap === "lead" && !m.left_out.length) delete r.measures[group]; else r.measures[group] = m; bar.draft = JSON.stringify(r) === JSON.stringify(d.rules) ? null : r }
    function name(id) { var v = d.devices.filter(function(v) { return v.id === id })[0]; return v ? v.name : id }
    T { visible: page.d && !page.one; width: parent.width; soft: true; text: qsTr("Nothing to settle") }
    Section { visible: page.one !== null; text: qsTr("First") }
    Choice { visible: page.one !== null; options: page.one ? [{ id: "", label: qsTr("Usual order") }].concat(page.one.devices.map(function(v) { return { id: v, label: page.name(v) } })) : []; value: page.rule.first[0] || ""; onPicked: page.edit(function(m) { m.first = id ? [id] : [] }) }
    // The average of two step counts means nothing, so there is a choice only for levels.
    Section { visible: page.one !== null && page.one.level; text: qsTr("When two overlap") }
    Choice { visible: page.one !== null && page.one.level; options: [{ id: "lead", label: qsTr("First counts") }, { id: "average", label: qsTr("Average") }]; value: page.rule.overlap === "average" ? "average" : "lead"; onPicked: page.edit(function(m) { m.overlap = id }) }
    Section { visible: page.one !== null; text: qsTr("Use") }
    Repeater { model: page.one ? page.one.devices : []; Toggle { text: page.name(modelData); on: page.rule.left_out.indexOf(modelData) < 0; onClicked: page.edit(function(m) { m.left_out = on ? m.left_out.concat([modelData]) : m.left_out.filter(function(x) { return x !== modelData }) }) } }
    RulesBar { id: bar }
}
