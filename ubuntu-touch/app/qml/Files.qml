import QtQuick 2.12
import "."

Page {
    id: page
    property string given: ""    // a file already handed over
    property string kind: ""     // what it turned out to be
    property string busy: ""
    property var result: null
    title: qsTr("Files")
    onGivenChanged: if (given) { result = null; window.ask("look", { file: given }, function(x) { kind = x.kind; if (kind !== "locked") bring("") }) }
    function bring(pass) { busy = qsTr("Reading"); Core.ask("bring", { file: given, pass: pass || undefined }, function(ok, no) { busy = ""; if (no) { window.say(Ui.trouble(no)); if (no !== "pass") { given = ""; kind = "" } return } result = ok; given = ""; kind = ""; word.text = ""; window.greet() }) }
    function write(op, args) { busy = op === "backup" ? qsTr("Locking") : qsTr("Writing"); Core.ask(op, args, function(ok, no) { busy = ""; if (no) return window.say(Ui.trouble(no)); if (op === "backup") { one.text = ""; two.text = ""; open.on = false } window.send(ok.file, function() { if (op === "backup") window.change("backed") }) }) }
    readonly property var names: ({ ebbflow: "Ebbflow", locked: "Ebbflow", gadgetbridge: "Gadgetbridge", amazfish: "Amazfish", apple: "Apple Health", fitbit: "Fitbit", samsung: "Samsung Health", table: "CSV" })

    T { visible: page.busy !== ""; width: parent.width; text: page.busy; size: 24; topPadding: Ui.dp(20); bottomPadding: Ui.dp(20); SequentialAnimation on opacity { running: page.busy !== ""; loops: Animation.Infinite; NumberAnimation { to: .35; duration: 700 } NumberAnimation { to: 1; duration: 700 } } }
    Column { visible: page.result !== null; width: parent.width
        T { width: parent.width; size: 32; text: page.result ? Ui.readings(page.result.added) : "" }
        T { width: parent.width; soft: true; bottomPadding: Ui.dp(14); text: page.result ? page.names[page.result.kind] + "   " + (page.result.from || "") + " – " + (page.result.until || "") + (page.result.skipped > 0 ? "   " + qsTr("%1 lines left out").arg(page.result.skipped) : "") : "" }
        T { visible: text !== ""; width: parent.width; color: Ui.warn; bottomPadding: Ui.dp(14); text: page.result && page.result.left.length ? qsTr("Off, so left out: %1").arg(page.result.left.join(", ")) : "" }
        Word { visible: page.result !== null && page.result.left.length > 0; text: qsTr("Signals"); onClicked: window.push("Signals", {}) }
        Word { strong: true; text: qsTr("See it"); onClicked: window.home(0) } }

    Column { visible: page.kind === "locked" && page.busy === ""; width: parent.width; spacing: Ui.dp(12)
        Field { id: word; hidden: true; hint: qsTr("Passphrase"); onAccepted: page.bring(text) }
        Word { strong: true; text: qsTr("Open"); enabled: word.text !== ""; onClicked: page.bring(word.text) } }

    Column { visible: page.kind === "" && page.busy === ""; width: parent.width; spacing: Ui.dp(4)
        Section { text: qsTr("In") }
        Word { text: qsTr("Open a file"); size: 20; onClicked: window.pick(function(f) { page.given = ""; page.given = f }) }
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
        Row2 { id: open; property bool on: false; text: qsTr("Back up"); value: window.hello.backedDays === undefined ? qsTr("Never") : window.hello.backedDays < 1 ? qsTr("Today") : qsTr("%1 d ago").arg(window.hello.backedDays); onClicked: on = !on }
        Column { visible: open.on; width: parent.width; spacing: Ui.dp(10)
            Field { id: one; hidden: true; hint: qsTr("Passphrase, 12 or more") }
            Field { id: two; hidden: true; hint: qsTr("Again") }
            T { width: parent.width; size: 13; color: Ui.warn; text: two.text !== "" && one.text !== two.text ? qsTr("Not the same") : qsTr("Nobody can reset it.") }
            Word { strong: true; text: qsTr("Lock and save"); enabled: one.text.length >= 12 && one.text === two.text; onClicked: page.write("backup", { pass: one.text }) } }
        Row2 { text: qsTr("Export"); value: qsTr("Not locked"); onClicked: page.write("export", {}) } }
}
