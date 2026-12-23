import QtQuick 2.12
import "."

Page {
    id: page
    property string a: ""
    property string b: ""
    property int lag: 0
    property var d: null
    title: d ? d.title : ""
    under: d && d.days ? qsTr("%1 days   %2").arg(d.days).arg(d.dates) : ""
    function reload() { window.ask("link", { a: a, b: b, lag: lag }, function(x) { if (!page) return; d = x }) }
    function word(say) { var x = a, y = b; window.change("word", { a: a, b: b, say: say }, function() { window.pop(); window.say(qsTr("Set aside"), qsTr("Undo"), function() { window.change("word", { a: x, b: y }) }) }) }
    readonly property var names: [qsTr("Less"), qsTr("Middle"), qsTr("More")]
    T { width: parent.width; visible: page.d && page.d.effect !== undefined; text: visible ? page.d.effect : ""; size: 40 }
    T { width: parent.width; visible: page.d && page.d.effect !== undefined; soft: true; text: visible ? qsTr("per %1").arg(page.d.per) + (page.lag > 0 ? qsTr(", next day") : "") : "" }
    T { width: parent.width; visible: page.d && page.d.range !== undefined; size: 13; soft: true; bottomPadding: Ui.dp(8); text: visible ? qsTr("Likely %1").arg(page.d.range) : "" }
    T { width: parent.width; visible: page.d && page.d.explained !== undefined; text: visible ? qsTr("Explained by %1").arg(Ui.lower(page.d.explained)) : "" }

    Section { visible: page.d && page.d.groups.length > 0; text: page.d ? page.d.bLabel : ""; about: page.d ? qsTr("Your days in three groups, by %1.").arg(Ui.lower(page.d.aLabel)) : "" }
    Fig { visible: page.d && page.d.groups.length > 0; width: parent.width; height: Ui.dp(220); kind: "columns"; extra: ({}); figure: page.d ? page.d.groups.map(function(g, i) { return { label: page.names[i], days: g.days, box: g.box } }) : []; Accessible.name: qsTr("Three groups of days") }
    Row { visible: page.d && page.d.groups.length > 0; width: parent.width
        Repeater { model: page.d ? page.d.groups : []; Column { width: parent.width / 3
            T { width: parent.width; horizontalAlignment: Text.AlignHCenter; text: modelData.middle || ""; size: 18 }
            T { width: parent.width; horizontalAlignment: Text.AlignHCenter; text: modelData.of || ""; size: 12; soft: true } } } }
    T { width: parent.width; horizontalAlignment: Text.AlignHCenter; size: 13; soft: true; text: page.d ? page.d.aLabel + (page.lag > 0 ? qsTr(", the day before") : "") : "" }

    Section { visible: page.d && page.d.climbs !== undefined; text: qsTr("How sure") }
    Repeater { model: page.d && page.d.climbs ? page.d.climbs : []
        Item { width: parent.width; height: Math.max(Ui.dp(44), step.implicitHeight + Ui.dp(10)); Accessible.role: Accessible.StaticText; Accessible.name: modelData.label + ", " + (modelData.passed ? qsTr("yes") : qsTr("not yet"))
            Fig { id: dot; anchors.verticalCenter: parent.verticalCenter; width: Ui.dp(18); height: width; kind: "cell"; extra: index; figure: modelData.passed ? 1 : 0 }
            T { id: step; anchors { left: dot.right; leftMargin: Ui.dp(14); right: more.left; verticalCenter: parent.verticalCenter } text: modelData.label; soft: !modelData.passed }
            Info { id: more; anchors { right: parent.right; rightMargin: -Ui.dp(10); verticalCenter: parent.verticalCenter } title: modelData.label; text: modelData.info } } }
    Section { visible: page.d && page.d.accounted !== undefined && page.d.accounted.length > 0; text: qsTr("Taken out"); about: qsTr("Each could have made the link. It was measured without them.") }
    T { width: parent.width; visible: page.d && page.d.accounted !== undefined; size: 14; text: visible ? page.d.accounted.join("   ") : "" }

    Item { width: 1; height: Ui.dp(18) }
    Row2 { visible: page.d ? true : false; text: page.d && page.d.test ? qsTr("Your test") : qsTr("Test it"); value: ">"; onClicked: page.d.test ? window.push("Test", { id: page.d.test }) : window.push("TestNew", { from: page.a, result: page.b }) }
    Row2 { visible: page.d && page.d.reason !== undefined; text: page.d && page.d.reason ? page.d.reason : ""; under: qsTr("Your reason"); value: qsTr("Remove"); onClicked: window.change("word", { a: page.a, b: page.b }) }
    Row2 { text: qsTr("Another reason"); onClicked: window.choose(qsTr("Another reason"), page.d.reasons, function(id) { window.change("word", { a: page.a, b: page.b, say: "reason", reason: id }) }) }
    Row2 { text: qsTr("Can’t be"); onClicked: page.word("no") }
    Row2 { text: qsTr("Forget it"); onClicked: page.word("forget") }
}
