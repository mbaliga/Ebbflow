import QtQuick 2.12
import "."

Page {
    id: page
    property string a: ""
    property string b: ""
    property int lag: 0
    property var d: null
    title: d && d.edge ? Ui.link(d.edge) : d ? d.aLabel + "  +  " + d.bLabel : ""
    under: d && d.edge ? qsTr("%1 days").arg(d.edge.n) + (d.edge.reason ? "   " + qsTr("Reason: %1").arg(d.edge.reason) : "") : ""
    function reload() { window.ask("link", { a: a, b: b, lag: lag }, function(x) { if (!page) return; d = x }) }
    function word(say, reason) { window.change("word", { a: a, b: b, say: say, reason: reason }, function() { window.pop(); window.say(qsTr("Set aside"), qsTr("Undo"), function() { window.change("word", { a: a, b: b }) }) }) }
    readonly property var names: [qsTr("Less"), qsTr("Middle"), qsTr("More")]
    Section { visible: page.d && page.d.groups.length > 0; text: page.d ? page.d.bLabel : ""; about: page.d ? qsTr("Your days in three groups, by %1. Something else may move both.").arg(Ui.lower(page.d.aLabel)) : "" }
    Fig { visible: page.d && page.d.groups.length > 0; width: parent.width; height: Ui.dp(240); kind: "columns"; extra: ({}); figure: page.d ? page.d.groups.map(function(g, i) { return { label: page.names[i], days: g.days, box: g.box } }) : []; Accessible.name: qsTr("Three groups of days") }
    Row { visible: page.d && page.d.groups.length > 0; width: parent.width
        Repeater { model: page.d ? page.d.groups : []; Column { width: parent.width / 3
            T { width: parent.width; horizontalAlignment: Text.AlignHCenter; text: modelData.middle || ""; size: 18 }
            T { width: parent.width; horizontalAlignment: Text.AlignHCenter; text: modelData.of || ""; size: 12; soft: true } } } }
    T { width: parent.width; horizontalAlignment: Text.AlignHCenter; size: 13; soft: true; text: page.d ? page.d.aLabel + (page.lag > 0 ? qsTr(", the day before") : "") : "" }
    Item { width: 1; height: Ui.dp(26) }
    Row2 { text: qsTr("Not so"); onClicked: page.word("no") }
    Row2 { text: qsTr("Another reason"); onClicked: window.choose(qsTr("Another reason"), page.d.reasons, function(id) { window.change("word", { a: page.a, b: page.b, say: "reason", reason: id }) }) }
    Row2 { text: qsTr("Forget it"); onClicked: page.word("forget") }
}
