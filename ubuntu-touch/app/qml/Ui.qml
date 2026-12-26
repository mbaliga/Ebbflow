pragma Singleton
import QtQuick 2.12

// Hyle's colours and sizes, and the few phrases more than one screen uses.
QtObject {
    property string look: "phone" // phone, dark, light
    property bool phoneDark: true
    readonly property bool dark: look === "phone" ? phoneDark : look === "dark"
    property real unit: 1
    property real type: 1
    function dp(n) { return n * unit }
    // Large text grows with the setting; what is large already grows half as much.
    function sp(n) { return Math.round(n * unit * (n < 24 ? type : 1 + (type - 1) / 2)) }

    readonly property color paper: dark ? "#0E0F12" : "#F7F6F3"
    readonly property color raised: dark ? "#16181D" : "#FFFFFF"
    readonly property color inset: dark ? "#20242B" : "#E9E7E2"
    readonly property color ink: dark ? "#ECEDEF" : "#17181C"
    readonly property color mid: dark ? "#A3A9B5" : "#5A5F6B"
    readonly property color accent: dark ? "#A593FF" : "#5B45D6"
    readonly property color glow: dark ? "#CCEC75" : "#5E7F0A"
    readonly property color warn: dark ? "#E9A23B" : "#8F5A00"

    function lower(t) { return t.length > 1 && t.charAt(1) === t.charAt(1).toUpperCase() && t.charAt(1) !== " " ? t : t.charAt(0).toLowerCase() + t.slice(1) }

    function trouble(code) {
        return ({ empty: qsTr("Nothing in this file"), unknown: qsTr("Can’t read this kind of file"), damaged: qsTr("Damaged or cut off"), toobig: qsTr("Too big for this phone"), pass: qsTr("Wrong passphrase"),
            short: qsTr("12 characters or more"), full: qsTr("Phone is full"), newer: qsTr("Made by a newer Ebbflow"), sample: qsTr("Leave the sample first"), gone: qsTr("File not found"), future: qsTr("Not yet"), refused: qsTr("Not something to test"), off: qsTr("Turned off in Signals"), unwiped: qsTr("Gone from Ebbflow. The phone is too full to wipe it yet.") })[code] || qsTr("That didn’t work")
    }
    function kind(k) {
        return ({ watch: qsTr("Watch"), band: qsTr("Band"), ring: qsTr("Ring"), phone: qsTr("Phone"), chest_strap: qsTr("Chest strap"), head: qsTr("Headset"), scale: qsTr("Scale"), other: qsTr("Other"), unknown: qsTr("Unknown") })[k] || k
    }
    function source(src) {
        return ({ "import:healthconnect": "Health Connect", "import:healthkit": "Apple Health", "import:gadgetbridge": "Gadgetbridge", "import:amazfish": "Amazfish", "import:fitbit": "Fitbit", "import:samsunghealth": "Samsung Health",
            "import:table": "CSV", "import:phone-steps": qsTr("Phone steps"), "import:phone": qsTr("Phone"), "import:phone-looks": qsTr("Phone"), "import:usage": qsTr("App use"), "sample:ebbflow": qsTr("Sample") })[src] || src.replace(/^(import|app):/, "")
    }
    function count(n) { var s = String(n); for (var i = s.length - 3; i > 0; i -= 3) s = s.slice(0, i) + "," + s.slice(i); return s }
    function days(n) { return n === 1 ? qsTr("1 day") : qsTr("%1 days").arg(count(n)) }
    function added(n) { return n > 0 ? readings(n) : qsTr("Nothing new") }
    function readings(n) { return n === 1 ? qsTr("1 reading") : qsTr("%1 readings").arg(count(n)) }
}
