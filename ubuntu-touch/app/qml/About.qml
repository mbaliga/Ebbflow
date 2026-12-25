import QtQuick 2.12
import "."

Page {
    title: qsTr("Privacy")
    T { width: parent.width; text: qsTr("No account. No network. The record stays on this phone."); size: 20; bottomPadding: Ui.dp(14) }
    T { width: parent.width; soft: true; text: Steps.state === "ready" ? qsTr("Steps: counted by this phone") : Steps.state === "looking" ? qsTr("Steps: waiting for this phone’s counter") : qsTr("Steps: this phone has no counter") }
    T { width: parent.width; soft: true; topPadding: Ui.dp(10); text: qsTr("Mood, weight, periods and the like: off until you turn them on") }
    T { width: parent.width; soft: true; topPadding: Ui.dp(10); text: qsTr("Not a medical device.") }
    Section { text: qsTr("Made with") }
    T { width: parent.width; size: 14; soft: true; text: "Ebbflow  Apache-2.0\nQt  LGPL-3.0\nOpenJDK  GPL-2.0 with Classpath Exception\nKotlin, kotlinx  Apache-2.0\nSQLite  public domain\nsqlite-jdbc  Apache-2.0\nHyle Grotesk Plus  OFL-1.1" }
    T { width: parent.width; size: 14; soft: true; topPadding: Ui.dp(14); text: "Ebbflow " + Phone.version + "\ngithub.com/mbaliga/ebbflow/issues" }
}
