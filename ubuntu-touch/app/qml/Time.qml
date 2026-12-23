import QtQuick 2.12
import "."

Page {
    id: page
    root: true
    property string view: "day"
    property var d: null         // the day
    property var weeks: null         // the weeks
    property var year: null         // the year
    property string line: ""     // the signal under the devices
    property string held: ""     // the signal of the year
    property int spot: -1        // a day pressed in the year
    title: view === "day" && d ? (d.isToday ? qsTr("Today") : d.weekday) : qsTr("Time")
    under: view === "day" && d ? (d.isToday ? d.weekday + "  " : "") + d.date : ""
    onViewChanged: reload()
    function reload() {
        if (view === "day") window.ask("day", { day: window.day }, function(x) { if (!page) return; d = x; if (!x.lines.settled.some(function(s) { return s.key === line })) line = x.lines.settled.length ? (x.lines.settled.filter(function(s) { return s.key === "steps" })[0] || x.lines.settled[0]).key : "" })
        else if (view === "weeks") window.ask("weeks", {}, function(x) { if (page) weeks = x })
        else window.ask("year", { key: held || undefined }, function(x) { if (!page) return; year = x; spot = -1; if (x.key) held = x.key })
    }
    readonly property var settled: d ? d.lines.settled.filter(function(s) { return s.key === line })[0] || null : null
    readonly property var textures: { var t = {}; if (d) d.lines.devices.forEach(function(v, i) { t[v.id] = i }); return t }
    function date(i) { var t = new Date(year.first + "T12:00:00"); t.setDate(t.getDate() + i); return t }
    actions: [ DayBefore { d: page.view === "day" ? page.d : null }, DayAfter { d: page.view === "day" ? page.d : null } ]

    Choice { options: [{ id: "day", label: qsTr("Day") }, { id: "weeks", label: qsTr("Weeks") }, { id: "year", label: qsTr("Year") }]; value: page.view; onPicked: page.view = id }

    Column { visible: page.view === "day" && page.d !== null; width: parent.width; spacing: Ui.dp(6)
        readonly property bool bare: page.d && page.d.lines.devices.length + page.d.lines.phone.length === 0
        T { visible: parent.bare; text: "–"; size: 32; soft: true; topPadding: Ui.dp(20) }
        Section { visible: page.d && page.d.lines.devices.length > 0; text: qsTr("Devices"); about: qsTr("When each one was recording. The bright line is who counted. They are never added up. Press it to change who.") }
        Repeater { model: page.d ? page.d.lines.devices : []
            Item { width: parent.width; height: name.height + Ui.dp(24); Accessible.role: Accessible.StaticText; Accessible.name: modelData.name
                T { id: name; text: modelData.name; size: 14; width: parent.width }
                Fig { anchors { top: name.bottom; topMargin: Ui.dp(2) } width: parent.width; height: Ui.dp(16); kind: "lanes"; figure: modelData.spans; extra: ({ texture: index }) } } }
        Choice { visible: page.settled !== null; options: page.d ? page.d.lines.settled.filter(function(s) { return ["steps", "hr", "sleep.minutes", "exercise.minutes", "energy.active", "distance"].indexOf(s.key) >= 0 }).slice(0, 4).map(function(s) { return { id: s.key, label: s.label } }) : []; value: page.line; onPicked: page.line = id }
        Press { visible: page.settled !== null; width: parent.width; implicitHeight: told.height + Ui.dp(66); name: page.settled ? qsTr("%1, %2. Who counted").arg(page.settled.label).arg(page.settled.text) : ""
            onClicked: window.push("Stretches", { line: page.settled, devices: page.d.lines.devices, day: page.d.day })
            T { id: told; text: page.settled ? page.settled.text : ""; size: 22; width: parent.width }
            Fig { anchors { top: told.bottom; topMargin: Ui.dp(4) } width: parent.width; height: Ui.dp(56); kind: "lanes"; figure: page.settled ? page.settled.stretches : []; extra: ({ textures: page.textures, hours: page.settled ? page.settled.hours : [] }) } }
        Item { visible: !parent.bare; width: parent.width; height: Ui.dp(20); Repeater { model: [0, 6, 12, 18, 24]; T { text: modelData; size: 12; soft: true; x: index / 4 * parent.width - (index === 0 ? 0 : index === 4 ? width : width / 2) } } }
        Repeater { model: page.d ? page.d.lines.phone : []
            Item { width: parent.width; height: phoneName.height + Ui.dp(22); Accessible.role: Accessible.StaticText; Accessible.name: modelData.name
                T { id: phoneName; text: modelData.name; size: 14; soft: true } Fig { anchors { top: phoneName.bottom; topMargin: Ui.dp(2) } width: parent.width; height: Ui.dp(14); kind: "lanes"; opacity: .7; figure: modelData.spans; extra: ({ texture: 0 }) } } }
    }

    Column { visible: page.view === "weeks" && page.weeks !== null; width: parent.width; spacing: Ui.dp(2)
        T { visible: page.weeks && page.weeks.signals.length === 0; text: "–"; size: 32; soft: true; topPadding: Ui.dp(20) }
        Repeater { model: page.weeks ? page.weeks.signals : []
            Press { width: parent.width; implicitHeight: row.implicitHeight + Ui.dp(74); onClicked: window.push("Signal", { key: modelData.key }); readonly property var c: modelData.changes[0] || null
                name: modelData.label + (c ? ", " + c.before + " > " + c.after + ", " + c.from : "")
                Item { id: row; width: parent.width; implicitHeight: weekLabel.height + (moved.visible ? moved.height : 0)
                    T { id: weekLabel; text: modelData.label; soft: true; width: parent.width - since.width - Ui.dp(8) }
                    T { id: moved; visible: parent.parent.c !== null; anchors.top: weekLabel.bottom; width: parent.width; text: visible ? parent.parent.c.before + "  >  " + parent.parent.c.after : ""; size: 20 }
                    T { id: since; visible: moved.visible; anchors { right: parent.right; baseline: weekLabel.baseline } text: visible ? parent.parent.c.from : ""; size: 13; soft: true } }
                Fig { anchors { top: row.bottom; topMargin: Ui.dp(2) } width: parent.width; height: Ui.dp(64); kind: "strip"; figure: modelData.strip; extra: ({ low: modelData.normal ? modelData.normal.low : undefined, high: modelData.normal ? modelData.normal.high : undefined, changes: modelData.changes }) } } }
        Item { visible: page.weeks && page.weeks.signals.length > 0; width: parent.width; height: Ui.dp(22); T { text: page.weeks ? page.weeks.from : ""; size: 12; soft: true } T { anchors.right: parent.right; text: qsTr("Today"); size: 12; soft: true } }
    }

    Column { visible: page.view === "year" && page.year !== null; width: parent.width; spacing: Ui.dp(8)
        T { visible: page.year && !page.year.key; text: "–"; size: 32; soft: true; topPadding: Ui.dp(20) }
        Choice { visible: page.year && page.year.key !== undefined; options: page.year && page.year.keys ? page.year.keys : []; value: page.held; onPicked: { page.held = id; page.reload() } }
        Fig { id: sky; visible: page.year && page.year.key !== undefined; width: parent.width; height: width / 53 * 7 * 1.7 + Ui.sp(20); kind: "year"; figure: page.year ? page.year.days : []; extra: page.year ? ({ low: page.year.low, high: page.year.high, months: page.year.months, spot: page.spot, marks: page.year.marks }) : ({}); Accessible.name: page.year ? qsTr("A year of %1").arg(page.year.label) : ""
            MouseArea { anchors.fill: parent; onClicked: { var i = Math.floor(mouse.x / (width / 53)) * 7 + Math.max(0, Math.min(6, Math.floor(mouse.y / ((height - Ui.sp(20)) / 7)))); page.spot = page.year.days[i] !== null && page.year.days[i] !== undefined ? i : -1 } } }
        Row2 { visible: page.spot >= 0; text: visible ? Qt.formatDate(page.date(page.spot), "ddd d MMM") : ""; value: ">"; onClicked: { window.look(Qt.formatDate(page.date(page.spot), "yyyy-MM-dd")); page.view = "day" } }
        Row { visible: page.spot < 0 && page.year && page.year.middle !== undefined; width: parent.width
            Repeater { model: page.year && page.year.middle !== undefined ? [[page.year.lowText, qsTr("Lowest")], [page.year.middle, qsTr("Middle")], [page.year.highText, qsTr("Highest")]] : []
                Column { width: parent.width / 3; T { width: parent.width; text: modelData[0]; size: 20; font.weight: Font.Normal } T { width: parent.width; text: modelData[1]; size: 13; soft: true } } } }
        Item { width: 1; height: Ui.dp(6) }
        Repeater { model: page.year && page.year.marks ? page.year.marks : []; Row2 { text: modelData.label; value: modelData.when; onClicked: { window.look(Qt.formatDate(page.date(modelData.from), "yyyy-MM-dd")); page.view = "day" } } }
    }
}
