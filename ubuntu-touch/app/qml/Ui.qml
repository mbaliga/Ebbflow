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

    // How a day stands among days like it: a word or two, and nothing when it is usual.
    function tag(s) {
        switch (s.code) {
        case "highest": return s.clock ? qsTr("Latest of %1").arg(s.n) : qsTr("Highest of %1").arg(s.n)
        case "lowest": return s.clock ? qsTr("Earliest of %1").arg(s.n) : qsTr("Lowest of %1").arg(s.n)
        case "high": return s.clock ? qsTr("Late") : qsTr("High")
        case "low": return s.clock ? qsTr("Early") : qsTr("Low")
        case "usual": return qsTr("Usual")
        }
        return ""
    }
    // The same aloud, with what it is compared with.
    function aloud(s) { return s.code === "few" ? "" : ", " + tag(s) + ", " + s.n + " " + s.weekday }
    readonly property var phrases: ({
        "sleep.minutes": [qsTr("long sleep"), qsTr("short sleep")], "steps": [qsTr("many steps"), qsTr("few steps")],
        "hr.resting": [qsTr("high resting pulse"), qsTr("low resting pulse")], "hrv.rmssd": [qsTr("high HRV"), qsTr("low HRV")], "hrv.sdnn": [qsTr("high HRV"), qsTr("low HRV")],
        "exercise.minutes": [qsTr("more exercise"), qsTr("less exercise")], "phone.screen.minutes": [qsTr("more screen"), qsTr("less screen")], "screen.minutes": [qsTr("more phone"), qsTr("less phone")],
        "sleep.midpoint": [qsTr("late night"), qsTr("early night")], "mood": [qsTr("good mood"), qsTr("low mood")], "energy.felt": [qsTr("high energy"), qsTr("low energy")]
    })
    function capital(t) { return t.charAt(0).toUpperCase() + t.slice(1) }
    function headline(d) {
        if (d.headline.length === 0) return d.signals.some(function(s) { return s.stand.code !== "few" }) ? qsTr("A usual %1").arg(d.weekday) : ""
        return capital(d.headline.map(function(h) { return phrases[h.key][h.up ? 0 : 1] }).join(", "))
    }
    function direction(e) { return e.clock ? (e.up ? qsTr("later") : qsTr("earlier")) : e.level ? (e.up ? qsTr("higher") : qsTr("lower")) : (e.up ? qsTr("more") : qsTr("less")) }
    function lower(t) { return t.length > 1 && t.charAt(1) === t.charAt(1).toUpperCase() && t.charAt(1) !== " " ? t : t.charAt(0).toLowerCase() + t.slice(1) }
    function link(e) { return e.lag > 0 ? qsTr("%1  >  %2 %3").arg(e.aLabel).arg(direction(e)).arg(lower(e.bLabel)) : qsTr("%1  +  %2 %3").arg(e.aLabel).arg(direction(e)).arg(lower(e.bLabel)) }

    function why(code) {
        return ({ your_choice: qsTr("your choice"), activity: qsTr("workout"), measure: qsTr("first for this"), kind: qsTr("first by kind"), main: qsTr("main device"), provisional: qsTr("worn more"), only_one: qsTr("only one") })[code] || ""
    }
    function trouble(code) {
        return ({ empty: qsTr("Nothing in this file"), unknown: qsTr("Can’t read this kind of file"), damaged: qsTr("Damaged or cut off"), toobig: qsTr("Too big for this phone"), pass: qsTr("Wrong passphrase"),
            short: qsTr("12 characters or more"), full: qsTr("Phone is full"), newer: qsTr("Made by a newer Ebbflow"), sample: qsTr("Leave the sample first"), gone: qsTr("File not found"), future: qsTr("Not yet") })[code] || qsTr("That didn’t work")
    }
    function kind(k) {
        return ({ watch: qsTr("Watch"), band: qsTr("Band"), ring: qsTr("Ring"), phone: qsTr("Phone"), chest_strap: qsTr("Chest strap"), head: qsTr("Headset"), scale: qsTr("Scale"), other: qsTr("Other"), unknown: qsTr("Unknown") })[k] || k
    }
    function source(src) {
        return ({ "import:healthconnect": "Health Connect", "import:healthkit": "Apple Health", "import:gadgetbridge": "Gadgetbridge", "import:amazfish": "Amazfish", "import:fitbit": "Fitbit", "import:samsunghealth": "Samsung Health",
            "import:table": "CSV", "import:phone-steps": qsTr("Phone steps"), "import:phone": qsTr("Phone"), "import:phone-looks": qsTr("Phone"), "import:usage": qsTr("App use"), "sample:ebbflow": qsTr("Sample") })[src] || src.replace(/^(import|app):/, "")
    }
    function count(n) { return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, "\u2009") }
}
