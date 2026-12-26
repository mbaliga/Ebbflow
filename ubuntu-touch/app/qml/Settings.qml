import QtQuick 2.12
import "."

Page {
    id: page
    title: qsTr("Settings")
    Row2 { text: qsTr("Files"); value: window.hello.backedDays === undefined ? qsTr("No backup") : window.hello.backedDays < 1 ? qsTr("Backup sent today") : qsTr("Backup sent %1 d ago").arg(window.hello.backedDays); onClicked: window.push("Files", {}) }
    Row2 { text: qsTr("Devices"); onClicked: window.push("Sources", {}) }
    Row2 { text: qsTr("Signals"); onClicked: window.push("Signals", {}) }
    Section { text: qsTr("Look") }
    Choice { options: [{ id: "phone", label: qsTr("Phone") }, { id: "dark", label: qsTr("Dark") }, { id: "light", label: qsTr("Light") }]; value: Ui.look; onPicked: { Ui.look = id; Phone.put("look", id) } }
    Section { text: qsTr("Text") }
    Choice { options: [{ id: "1", label: "100%" }, { id: "1.3", label: "130%" }, { id: "1.6", label: "160%" }, { id: "2", label: "200%" }]; value: String(Ui.type); onPicked: { Ui.type = Number(id); Phone.put("type", Ui.type) } }
    Toggle { id: noise; text: qsTr("Sound"); on: String(Phone.get("sound", "true")) === "true"; onClicked: { on = !on; Phone.put("sound", on ? "true" : "false"); window.noises(on) } }
    Item { width: 1; height: Ui.dp(12) }
    Row2 { visible: !window.hello.sample; text: qsTr("See a sample"); onClicked: { window.home(0); window.change("sample", { on: true }) } }
    Row2 { text: qsTr("Privacy"); onClicked: window.push("About", {}) }
    Row2 { visible: !window.hello.sample; text: qsTr("Delete everything"); onClicked: window.choose(qsTr("Every reading, habit and rule goes, for good."), [{ id: "export", label: qsTr("Export first") }, { id: "yes", label: qsTr("Delete") }, { id: "no", label: qsTr("Keep") }], function(id) { if (id === "export") window.push("Files", {}); if (id === "yes") window.change("erase", {}, function() { window.day = ""; window.home(0) }) }) }
}
