import QtQuick 2.12
import "."

// Setting a test up. The length, the result and the days are fixed from the start.
Page {
    id: page
    property string from: ""
    property string result: ""
    property var d: null
    property int pick: -1        // which idea; the last is the person's own
    property int days: 42
    property string least: ""
    title: qsTr("New test")
    readonly property bool own: d !== null && pick === d.ideas.length
    readonly property var idea: d && pick >= 0 && !own ? d.ideas[pick] : null
    readonly property var results: idea ? idea.results : d ? d.results : []
    function reload() { window.ask("test.ideas", { from: from || undefined, result: result || undefined }, function(x) { if (!page) return; var first = d === null; d = x; if (first) { var at = -1; for (var i = 0; i < x.ideas.length; ++i) if (page.from && x.ideas[i].from === page.from) { at = i; break } take(at) } }) }
    function take(i) { pick = i; if (!results.some(function(r) { return r.id === result })) result = results.length ? results[0].id : ""; notice() }
    function notice() { least = ""; if (result) window.ask("test.least", { result: result, days: days }, function(x) { if (page) page.least = x.text || "" }) }
    Section { text: qsTr("Change"); about: qsTr("Never test medicine, fasting or losing sleep.") }
    Choice { options: page.d ? page.d.ideas.map(function(i, n) { return { id: String(n), label: i.change } }).concat([{ id: String(page.d.ideas.length), label: qsTr("Your own") }]) : []; value: String(page.pick); onPicked: page.take(Number(id)) }
    Field { id: name; visible: page.own; hint: qsTr("On those days") }
    Section { text: qsTr("Watch") }
    T { visible: page.d && page.results.length === 0; width: parent.width; soft: true; text: qsTr("Two weeks of readings first") }
    Choice { options: page.results; value: page.result; onPicked: { page.result = id; page.notice() } }
    Section { text: qsTr("Days") }
    Choice { options: page.d ? page.d.lengths.map(function(n) { return { id: String(n), label: String(n) } }) : []; value: String(page.days); onPicked: { page.days = Number(id); page.notice() } }
    T { visible: page.least !== ""; width: parent.width; size: 14; soft: true; text: qsTr("Could notice %1").arg(page.least) }
    Item { width: 1; height: Ui.dp(22) }
    Word { strong: true; text: qsTr("Start tomorrow"); enabled: page.result !== "" && (page.idea !== null || (page.own && name.text.trim() !== ""))
        onClicked: { var r = page.result, a = { change: page.own ? name.text : page.idea.change, from: page.own ? page.from || undefined : page.idea.from, result: r, days: page.days, lag: page.own ? (/^(sleep|hr)/.test(r) ? 1 : 0) : page.idea.lag }; window.change("test.new", a, function(t) { window.pop(); window.push("Test", { id: t.id }) }) } }
}
