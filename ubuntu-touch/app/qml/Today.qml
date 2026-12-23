import QtQuick 2.12
import "."

Page {
    id: page
    root: true
    property var d: null
    property bool every: false
    property string like: ""     // the days it is compared with; empty: the best choice
    readonly property bool blank: window.hello.empty === true
    title: !d || blank ? "" : d.isToday ? qsTr("Today") : d.weekday
    under: !d || blank ? "" : (d.isToday ? d.weekday + "  " : "") + d.date
    function reload() { window.ask("day", { day: window.day, like: like || undefined }, function(x) { if (!page) return; d = x }) }
    actions: [ DayBefore { d: page.d }, DayAfter { d: page.d } ]

    Loader { active: page.blank; width: parent.width; source: "Empty.qml"; visible: active }
    T { width: parent.width; visible: text !== "" && !page.blank; text: page.d ? page.d.headline : ""; size: 32; topPadding: Ui.dp(10) }
    Choice { visible: page.d && !page.blank && page.d.signals.length > 0; options: page.d ? page.d.likes : []; value: page.d ? page.d.like : ""; onPicked: { page.like = id; page.reload() } }
    Item { width: 1; height: Ui.dp(8) }
    T { width: parent.width; visible: page.d && !page.blank && page.d.signals.length === 0; text: "–"; size: 32; soft: true; topPadding: Ui.dp(20) }

    Repeater {
        model: page.d && !page.blank ? page.d.signals.filter(function(s) { return s.main || page.every }) : []
        Press {
            width: parent.width; implicitHeight: block.height + Ui.dp(14); onClicked: window.push("Signal", { key: modelData.key, day: window.day, like: page.d.like })
            name: modelData.aloud
            Column { id: block; width: parent.width
                Item { width: parent.width; readonly property bool stacked: label.implicitWidth + value.implicitWidth + tag.implicitWidth + Ui.dp(34) > width; height: value.height + (stacked ? label.height : 0)
                    T { id: label; text: modelData.label; soft: true; wrapMode: Text.NoWrap; y: parent.stacked ? 0 : value.baselineOffset - baselineOffset }
                    T { id: tag; visible: modelData.tag !== undefined; text: modelData.tag || ""; size: 14; wrapMode: Text.NoWrap; x: label.implicitWidth + Ui.dp(14); y: label.y + label.baselineOffset - baselineOffset }
                    T { id: value; x: parent.stacked ? 0 : parent.width - width; y: parent.stacked ? label.height : 0; text: modelData.text; size: 22; wrapMode: Text.NoWrap; font.weight: Font.Normal } }
                Fig { width: parent.width; height: Ui.dp(32); kind: "spread"; figure: modelData.days; extra: modelData.at } }
        }
    }
    Word { visible: page.d && page.d.signals.some(function(s) { return !s.main }); text: page.every ? qsTr("Less") : qsTr("More"); onClicked: page.every = !page.every }

    Repeater { model: page.d ? page.d.tests : []; Row2 { text: modelData.title; value: modelData.today ? qsTr("Today: do it") : qsTr("Today: as usual"); onClicked: window.push("Test", { id: modelData.id }) } }
    Section { visible: page.d && !page.blank; text: qsTr("Kind of day"); about: qsTr("Training, travel, ill and off days are compared with their own kind.") }
    Flow { visible: page.d && !page.blank; width: parent.width
        Repeater { model: page.d ? page.d.kinds : []
            Press { id: kind; readonly property var mark: page.d.marks.filter(function(m) { return m.label === modelData.label })[0] || null; width: kindText.implicitWidth + Ui.dp(22); name: modelData.label; checkable: true; on: mark !== null
                onClicked: mark ? window.change("unmark", { id: mark.id }) : window.change("mark", { kind: modelData.id, from: page.d.day }, function() { if (page.d.isToday) window.say(modelData.label, qsTr("Until I say"), function() { window.ask("day", {}, function(x) { var m = x.marks.filter(function(m) { return m.label === modelData.label })[0]; if (m) window.ask("unmark", { id: m.id }, function() { window.change("mark", { kind: modelData.id, from: x.day, goesOn: true }) }) }) }) })
                T { id: kindText; anchors.verticalCenter: parent.verticalCenter; text: modelData.label; color: kind.on ? Ui.ink : Ui.mid; font.weight: kind.on ? Font.Medium : Font.Normal }
                Rectangle { visible: kind.on; anchors { left: kindText.left; right: kindText.right; top: kindText.bottom; topMargin: Ui.dp(2) } height: Ui.dp(2); color: Ui.glow } } }
        Word { text: "+"; name: qsTr("Own kind"); size: 20; width: Ui.dp(36); onClicked: window.push("Kind", { day: page.d.day }) } }
}
