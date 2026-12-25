import QtQuick 2.12
import "."

Page {
    id: page
    property string given: ""    // a file already handed over
    readonly property string kind: desk.kind
    readonly property string busy: desk.busy
    title: qsTr("Files")
    onGivenChanged: if (given) desk.take(given)
    Component.onDestruction: desk.drop()
    readonly property var names: ({ ebbflow: "Ebbflow", locked: "Ebbflow", gadgetbridge: "Gadgetbridge", amazfish: "Amazfish", apple: "Apple Health", fitbit: "Fitbit", samsung: "Samsung Health", table: "CSV" })

    T { visible: page.busy !== ""; width: parent.width; text: page.busy; size: 24; topPadding: Ui.dp(20); bottomPadding: Ui.dp(20); SequentialAnimation on opacity { running: page.busy !== ""; loops: Animation.Infinite; NumberAnimation { to: .35; duration: 700 } NumberAnimation { to: 1; duration: 700 } } }
    Repeater { model: desk.results
        Column { width: parent.width
            readonly property var r: modelData
            T { width: parent.width; size: r.no ? 20 : 32; text: r.no || Ui.added(r.added) }
            T { visible: text !== ""; width: parent.width; soft: true; text: r.no ? "" : page.names[r.kind] + "   " + (r.from || "") + " – " + (r.until || "") + (r.skipped > 0 ? "   " + (r.skipped === 1 ? qsTr("1 line left out") : qsTr("%1 lines left out").arg(Ui.count(r.skipped))) : "") }
            Item { width: 1; height: Ui.dp(14) }
            T { visible: text !== ""; width: parent.width; color: Ui.warn; bottomPadding: Ui.dp(14); text: r.kept && r.kept.length ? qsTr("Off, so hidden: %1").arg(r.kept.join(", ")) : "" }
            T { visible: text !== ""; width: parent.width; color: Ui.warn; bottomPadding: Ui.dp(14); text: r.left && r.left.length ? qsTr("Off, so left out: %1. Turn on, then open the file again.").arg(r.left.join(", ")) : "" }
            T { visible: text !== ""; width: parent.width; color: Ui.warn; bottomPadding: Ui.dp(14); text: r.stopped && r.stopped.length ? qsTr("Taken out before, so not counted: %1").arg(r.stopped.map(Ui.source).join(", ")) : "" }
            Word { visible: r.stopped ? r.stopped.length > 0 : false; text: qsTr("Devices"); onClicked: window.push("Sources", {}) }
            Word { visible: (r.left || []).concat(r.kept || []).length > 0; text: qsTr("Signals"); onClicked: window.push("Signals", {}) } } }
    Word { visible: desk.results.some(function(r) { return !r.no }); strong: true; text: qsTr("See it"); onClicked: window.home(0) }

    Column { visible: page.kind === "locked" && page.busy === ""; width: parent.width; spacing: Ui.dp(12)
        Field { id: word; hidden: true; hint: qsTr("Passphrase"); onAccepted: desk.bring(text) }
        Word { strong: true; text: qsTr("Open"); enabled: word.text !== ""; onClicked: desk.bring(word.text) } }

    Column { visible: page.kind === "" && page.busy === ""; width: parent.width; spacing: Ui.dp(4)
        Section { text: qsTr("In") }
        Word { text: qsTr("Open a file"); size: 20; onClicked: window.pick(function(f, t) { desk.take(f, t) }) }
        Repeater { model: [
            ["Ebbflow", qsTr("A backup or export from any phone")],
            ["Gadgetbridge", qsTr("Data management  >  Export data")],
            ["Amazfish", qsTr("Its .db file. With no export in the app, copy the file over from a computer.")],
            ["Apple Health", qsTr("Health  >  your picture  >  Export All Health Data")],
            ["Fitbit", qsTr("takeout.google.com  >  Fitbit  >  the zip")],
            ["Samsung Health", qsTr("Settings  >  Download personal data  >  zip the folder")],
            ["CSV", qsTr("First line: signal,start,end,value,device,kind\n\nsteps,2026-12-01T09:00,2026-12-01T09:15,840,My watch,watch")]]
            Row2 { implicitHeight: Ui.dp(44); text: modelData[0]; onClicked: window.tell(modelData[0], modelData[1])
                Rectangle { anchors { right: parent.right; verticalCenter: parent.verticalCenter } width: Ui.dp(19); height: width; radius: width / 2; color: "transparent"; border { color: Ui.mid; width: Ui.dp(1.2) } T { anchors.centerIn: parent; text: "i"; size: 12; soft: true } } } }
        Section { text: qsTr("Out") }
        Row2 { id: open; property bool on: false; text: qsTr("Back up"); value: window.hello.backedDays === undefined ? qsTr("Never") : window.hello.backedDays < 1 ? qsTr("Sent today") : qsTr("Sent %1 d ago").arg(window.hello.backedDays); onClicked: on = !on }
        Column { visible: open.on; width: parent.width; spacing: Ui.dp(10)
            Field { id: one; hidden: true; hint: qsTr("Passphrase, 12 or more") }
            Field { id: two; hidden: true; hint: qsTr("Again") }
            T { width: parent.width; size: 13; color: Ui.warn; text: two.text !== "" && one.text !== two.text ? qsTr("Not the same") : qsTr("Nobody can reset it.") }
            Word { strong: true; text: qsTr("Lock and save"); enabled: one.text.length >= 12 && one.text === two.text; onClicked: { var p = one.text; one.text = ""; two.text = ""; open.on = false; desk.write("backup", { pass: p }) } } }
        Row2 { text: qsTr("Export"); value: qsTr("Not locked"); onClicked: desk.write("export", {}) }
        T { visible: text !== ""; width: parent.width; color: Ui.warn; text: desk.without ? qsTr("Off, so not in it: %1").arg(desk.without) : "" } }
}
