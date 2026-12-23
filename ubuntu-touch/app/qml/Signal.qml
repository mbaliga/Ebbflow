import QtQuick 2.12
import "."

Page {
    id: page
    property string key: ""
    property string day: ""
    property var s: null
    title: s ? s.label : ""
    under: s && s.stand ? Ui.tag(s.stand) + (s.stand.code === "few" ? "" : "   " + s.stand.n + " " + s.stand.weekday) : ""
    function reload() { window.ask("signal", { key: key, day: day }, function(x) { if (!page) return; s = x }) }
    // One scale for every like day, so their heights can be compared.
    readonly property var bounds: { var hi = 0, lo = Infinity; if (s) s.like.forEach(function(l) { l.hours.forEach(function(h) { if (h !== null) { hi = Math.max(hi, h); lo = Math.min(lo, h) } }) }); return { top: hi, low: hi > 0 && lo / hi > .3 ? lo * .85 : 0 } }

    T { width: parent.width; visible: text !== ""; text: page.s && page.s.text ? page.s.text : ""; size: 44; bottomPadding: Ui.dp(6) }
    T { width: parent.width; visible: page.s && page.s.hour ? true : false; text: page.s && page.s.hour ? qsTr("By %1:00").arg(page.s.hour) : ""; size: 13; soft: true }

    Section { visible: page.s ? true : false; text: qsTr("Weekdays"); about: qsTr("Twelve weeks. A dot is a day, the box the middle half, the thick line the middle day.") }
    Fig { visible: page.s ? true : false; width: parent.width; height: Ui.dp(178); kind: "columns"; figure: page.s ? page.s.weekdays : []; extra: page.s ? ({ at: page.s.weekdayIndex, value: page.s.value }) : ({}); Accessible.name: qsTr("Weekdays") }
    Section { visible: page.s && page.s.months.length > 1; text: qsTr("Months") }
    Fig { visible: page.s && page.s.months.length > 1; width: parent.width; height: Ui.dp(178); kind: "columns"; figure: page.s ? page.s.months : []; extra: ({}); Accessible.name: qsTr("Months") }

    Section { visible: page.s && page.s.like.length > 1; text: page.s ? qsTr("%1 %2s").arg(page.s.like.length).arg(page.s.weekday) : ""; about: qsTr("Hour by hour, midnight to midnight. The bright one is this day.") }
    Repeater { model: page.s && page.s.like.length > 1 ? page.s.like : []
        Item { width: parent.width; height: Ui.dp(32); Accessible.role: Accessible.StaticText; Accessible.name: modelData.date + ", " + (modelData.text || "")
            T { id: date; text: modelData.date; size: 13; soft: true; width: Ui.sp(54); anchors.bottom: parent.bottom; wrapMode: Text.NoWrap }
            Fig { anchors { left: date.right; right: amount.left; rightMargin: Ui.dp(10); bottom: parent.bottom } height: Ui.dp(26); kind: "hours"; figure: modelData.hours; extra: ({ top: page.bounds.top, low: page.bounds.low, own: index === page.s.like.length - 1 }) }
            T { id: amount; text: modelData.text || ""; size: 13; width: Ui.sp(62); horizontalAlignment: Text.AlignRight; anchors { right: parent.right; bottom: parent.bottom } wrapMode: Text.NoWrap } } }

    Section { visible: page.s ? true : false; text: qsTr("12 weeks"); about: qsTr("The band is your usual range: eight days in ten fall inside it.") }
    Fig { visible: page.s ? true : false; width: parent.width; height: Ui.dp(120); kind: "strip"; figure: page.s ? page.s.strip : []; extra: page.s && page.s.normal ? page.s.normal : ({}); Accessible.name: qsTr("12 weeks") }
    T { width: parent.width; visible: text !== ""; size: 14; soft: true; text: !page.s || !page.s.normal ? "" : !page.s.normal.ready ? qsTr("%1 of 14 days").arg(page.s.normal.n) : page.s.normal.activeDays !== undefined ? qsTr("%1 of 28 days").arg(page.s.normal.activeDays) : qsTr("Usual %1").arg(page.s.normal.text) }

    Section { visible: page.s && page.s.changes.length > 0; text: qsTr("Changed") }
    Repeater { model: page.s ? page.s.changes : []; Row2 { enabled: false; opacity: 1; text: modelData.before + "  >  " + modelData.after; value: modelData.from } }

    Section { visible: page.s && page.s.links.length > 0; text: qsTr("Moves together") }
    Repeater { model: page.s ? page.s.links : []; LinkRow { e: modelData } }

    Section { visible: page.s && page.s.sources.length > 0; text: qsTr("Devices"); about: qsTr("The share of days each one led.") }
    Repeater { model: page.s ? page.s.sources : []; Row2 { texture: index; text: modelData.name; value: Math.round(modelData.led * 100) + "%"; onClicked: window.push("Measure", { key: page.key }) } }
    Repeater { model: page.s ? page.s.shifts : []; T { width: parent.width; size: 13; soft: true; text: modelData.day + "   " + modelData.from + "  >  " + modelData.to } }
    Item { width: 1; height: Ui.dp(10) }
    Word { visible: page.s ? true : false; quiet: true; text: qsTr("Rename"); onClicked: window.push("Rename", { key: page.key, name: page.s.label }) }
}
