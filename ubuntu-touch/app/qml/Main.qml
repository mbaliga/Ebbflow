import QtQuick 2.12
import QtQuick.Window 2.12
import "."

Window {
    id: window
    width: Ui.dp(400); height: Ui.dp(800); minimumWidth: Ui.dp(320); minimumHeight: Ui.dp(480)
    visible: true; color: Ui.paper; title: "Ebbflow"

    property int stamp: 0        // goes up when the record changes
    property var hello: ({})
    property bool ready: false
    property string stuck: ""    // why the record can't be opened
    property bool keys: false    // a keyboard is moving the focus
    property int tab: 0
    readonly property var tabs: [{ page: "Today", name: qsTr("Today") }, { page: "Time", name: qsTr("Time") }, { page: "Habits", name: qsTr("Habits") }, { page: "Graph", name: qsTr("Graph") }]
    property string day: ""      // the day being looked at, in every room; empty is today

    function ask(op, args, then) { Core.ask(op, args || {}, function(ok, no) { if (no) { say(Ui.trouble(no)); if (no === "damaged") hurt(); if (no === "unwiped") greet() } else if (then) then(ok) }) }
    function change(op, args, then) { if (op !== "undo") toast.open = false; ask(op, args, function(ok) { greet(function() { if (then) then(ok) }) }) }
    function greet(then) { Core.ask("hello", { zone: Phone.zone(), h24: Qt.locale().timeFormat(Locale.ShortFormat).toLowerCase().indexOf("ap") < 0 }, function(h, no) { if (no) { if (ready && no !== "damaged") say(Ui.trouble(no)); else { ready = false; stuck = no } return } stuck = ""; hello = h; ready = true; stamp += 1; if (then) then() }) }
    /// Something in the record can't be read. Asking again tells whether it is the record itself, but not over and over.
    property double hurtAt: 0
    function hurt() { if (Date.now() - hurtAt > 10000) { hurtAt = Date.now(); greet() } }
    function push(page, props) { pages.append({ page: page, props: JSON.stringify(props || {}) }) }
    function pop() { if (sheet.open) sheet.open = false; else if (pages.count) pages.remove(pages.count - 1) }
    function home(i) { pages.clear(); if (tab !== i) { tab = i; if (sound.item) sound.item.play(i); if (tick.item) tick.item.play() } }
    function go(n) { var t = day ? new Date(day + "T12:00:00") : new Date(hello.today + "T12:00:00"); t.setDate(t.getDate() + n); look(Qt.formatDate(t, "yyyy-MM-dd")) }
    function look(d) { day = d >= hello.today ? "" : d; stamp += 1 }
    function noises(on) { sound.source = on ? "lomiri/Sound.qml" : ""; tick.source = on ? "lomiri/Tick.qml" : "" }
    function say(text, label, then) { toast.text = text; toast.label = label || ""; toast.then = then || null; toast.open = true; away.restart() }
    /// Changes something, goes back [pops] pages and offers to undo it. Here, and not on the page: the page may be gone by then.
    function act(op, args, text, pops) { var n = pages.count; change(op, args, function() { if (pages.count === n) for (var i = 0; i < (pops || 0); ++i) pop(); offer(text) }) }
    function offer(text) { say(text, qsTr("Undo"), function() { change("undo") }) }
    function mark(kind, day, goesOn) { change("mark", { kind: kind.id, from: day }, function(m) { if (goesOn) say(kind.label, qsTr("Until I say"), function() { change("mark.open", { id: m.id }) }) }) }
    /// A habit on a day that has passed: what is written down, and what can be.
    function past(h, day) { ask("habit.on", { id: h.id, day: day }, function(x) {
        var o = [], put = function(v) { change("log", { key: h.key, day: day, value: v }, function() { offer(x.label + "   " + x.date) }) }
        if (x.how === "scale") x.scale.forEach(function(w, i) { o.push({ id: String(x.lowest + i), label: w, value: x.known && Math.round(x.value) === x.lowest + i ? qsTr("Now") : "" }) })
        else if (x.key === "weight.kg") o.push({ id: "set", label: qsTr("Set"), value: x.text })
        else if (x.how === "amount") o.push({ id: String(x.step), label: qsTr("Add %1").arg(x.stepText), value: x.value > 0 ? x.text : "" })
        else if (!(x.value > 0)) o.push({ id: "1", label: qsTr("Done") })
        if (x.last) o.push({ id: "clear", label: x.how === "done" ? qsTr("Not done") : qsTr("Clear") })
        choose(x.label + "   " + x.date, o, function(id) { if (id === "clear") act("clear", { key: h.key, day: day }, x.label + "   " + x.date); else if (id === "set") push("Amount", { h: h, day: day }); else put(Number(id)) })
    }) }
    function tell(title, text) { sheet.title = title; sheet.text = text; sheet.options = []; sheet.open = true }
    function choose(title, options, then) { sheet.title = title; sheet.text = ""; sheet.options = options; sheet.then = then; sheet.open = true }
    /// Hands a file to another app, through the phone's own chooser.
    function send(path, backup) { hub.source = ""; hub.backup = backup === true; hub.path = path; hub.source = "lomiri/Send.qml"; if (hub.status === Loader.Error) { hub.source = ""; push("PathPage", { path: path }) } }
    function pick(then) { hub.source = ""; hub.picked = then; hub.source = "lomiri/Pick.qml"; if (hub.status === Loader.Error) { hub.source = ""; push("PathPage", {}) } }

    Component.onCompleted: {
        Ui.unit = Phone.unit(); Ui.phoneDark = Phone.dark; Ui.look = Phone.get("look", "phone"); Ui.type = Number(Phone.get("type", 1)); greet()
        // Files another app sends to Ebbflow. Off a phone there is no such thing, and nothing is lost.
        inbox.source = "lomiri/Inbox.qml"
        noises(String(Phone.get("sound", "true")) === "true")
    }
    Connections { target: Phone; onChanged: { Ui.phoneDark = Phone.dark; if (Qt.application.state === Qt.ApplicationActive && (ready || stuck)) greet() } }
    Connections { target: Steps; onWalked: Core.ask("steps", { from: from, until: until, n: count, boot: boot, total: total }, function(ok, no) { Steps.kept(!no); if (!no) greet() }) }
    // A new hour or a new day while the window stays open.
    Timer { interval: 20000; repeat: true; running: ready && Qt.application.state === Qt.ApplicationActive; property string shown: now(); function now() { return Qt.formatDateTime(new Date(), "yyyy-MM-dd hh") } onTriggered: if (shown !== now()) { shown = now(); greet() } }
    /// The file that is being read or written. It goes on whichever page is shown.
    QtObject {
        id: desk
        property string given: ""; property string kind: ""; property string busy: ""; property var results: []; property string without: "" // what is off, and so not in the file just written
        property var from: null   // what the phone handed it over with. The phone deletes its copy once that is finished with
        property var queue: []    // one file at a time; the others wait
        function shown() { return pages.count > 0 && pages.get(pages.count - 1).page === "Files" }
        function take(file, transfer) { if (!file) return; if (!busy && !given) results = []; queue = queue.concat([{ file: file, from: transfer || null }]); next() }
        function next() { if (busy || given || !queue.length) return; var f = queue[0]; queue = queue.slice(1); given = f.file; from = f.from; kind = ""
            Core.ask("look", { file: f.file }, function(x, no) { if (given !== f.file) return; if (no) return refused(no); kind = x.kind; if (kind !== "locked") bring("") }) }
        function bring(pass) { if (kind === "locked" && !pass) return; busy = qsTr("Reading"); Core.ask("bring", { file: given, pass: pass || undefined }, function(ok, no) { busy = ""
            if (no) { if (no === "pass" && shown()) window.say(Ui.trouble(no)); else refused(no); return }
            results = results.concat([ok]); free(); window.greet(function() { if (!shown()) window.say(Ui.added(ok.added)); next() }) }) }
        /// One that can't be read. Among others it is said in the list, or nobody would know which.
        function refused(no) { if (queue.length || results.length) results = results.concat([{ no: Ui.trouble(no) }]); if (!shown() || !results.length) window.say(Ui.trouble(no)); if (no === "damaged") hurt(); free(); next() }
        function free() { var t = from; given = ""; kind = ""; from = null; if (t && !queue.some(function(q) { return q.from === t })) t.finalize() }
        function write(op, args) { if (busy) return; busy = op === "backup" ? qsTr("Locking") : qsTr("Writing"); Core.ask(op, args, function(ok, no) { busy = ""; without = no || !shown() ? "" : ok.left.join(", "); if (no) window.say(Ui.trouble(no)); else window.send(ok.file, op === "backup"); next() }) }
        function drop() { results = []; without = ""; if (busy) return; if (given) free(); next() }
    }
    Loader { id: inbox }
    Loader { id: sound }
    Loader { id: tick }

    // While the sample shows, every screen says so.
    Item {
        id: made
        width: parent.width; height: window.hello.sample ? Ui.dp(48) : 0; visible: height > 0
        readonly property real side: Math.max(Ui.dp(22), (width - Ui.dp(620)) / 2)
        T { x: made.side; anchors.verticalCenter: parent.verticalCenter; text: qsTr("Sample"); color: Ui.warn; font.weight: Font.Medium }
        Word { anchors { right: parent.right; rightMargin: made.side; verticalCenter: parent.verticalCenter } text: qsTr("Leave"); name: qsTr("Leave the sample"); onClicked: { window.home(0); window.day = ""; window.change("sample", { on: false }) } }
    }
    Item {
        id: stage
        anchors { fill: parent; topMargin: made.height } focus: true
        Keys.onEscapePressed: window.pop()
        Keys.onBackPressed: window.pop()
        Keys.onPressed: if (event.key === Qt.Key_Tab || event.key === Qt.Key_Backtab) window.keys = true

        Repeater {
            model: window.tabs
            Loader {
                anchors { fill: parent; bottomMargin: bar.height }
                property bool wanted: window.tab === index
                property bool been: false
                onWantedChanged: if (wanted) been = true
                Component.onCompleted: if (wanted) been = true
                active: been && window.ready; visible: wanted; source: modelData.page + ".qml"
                enabled: wanted && pages.count === 0 && !sheet.open
                readonly property bool current: wanted && pages.count === 0
                readonly property int stamp: window.stamp
                property int shown: -1
                function fresh() { if (item && current && shown !== stamp) { shown = stamp; item.reload() } }
                onCurrentChanged: fresh(); onStampChanged: fresh(); onLoaded: fresh()
            }
        }
        Item {
            id: bar
            anchors { left: parent.left; right: parent.right; bottom: parent.bottom } height: Ui.dp(60); enabled: pages.count === 0 && !sheet.open
            Row {
                anchors.centerIn: parent; height: parent.height
                Repeater {
                    model: window.tabs
                    Press { width: Math.min(Ui.dp(130), (window.width - Ui.dp(12)) / 4); height: parent.height; name: modelData.name; on: window.tab === index; onClicked: window.home(index); Accessible.role: Accessible.PageTab; Accessible.selected: on
                        T { id: word; anchors.centerIn: parent; width: Math.min(implicitWidth, parent.width - Ui.dp(6)); fontSizeMode: Text.HorizontalFit; minimumPixelSize: Ui.dp(12); wrapMode: Text.NoWrap; horizontalAlignment: Text.AlignHCenter; text: modelData.name; color: parent.on ? Ui.ink : Ui.mid; font.weight: parent.on ? Font.Medium : Font.Normal }
                        Fig { visible: parent.on; kind: "cell"; figure: 1; extra: index; width: Ui.dp(9); height: width; anchors { horizontalCenter: parent.horizontalCenter; top: word.bottom; topMargin: Ui.dp(1) } } }
                }
            }
        }
        Loader { anchors.fill: parent; active: window.stuck !== "" && !window.ready; source: "Stuck.qml"; visible: active }
        ListModel { id: pages }
        Repeater {
            id: stack
            model: pages
            Loader {
                id: slot
                width: stage.width; height: stage.height; enabled: index === pages.count - 1 && !sheet.open; visible: index >= pages.count - 2
                source: model.page + ".qml"
                readonly property bool current: index === pages.count - 1
                readonly property int stamp: window.stamp
                property int shown: -1
                function fresh() { if (item && current && shown !== stamp) { shown = stamp; item.reload() } }
                onCurrentChanged: fresh(); onStampChanged: fresh()
                onLoaded: { var p = JSON.parse(model.props); for (var k in p) item[k] = p[k]; item.back.connect(window.pop); fresh() }
                NumberAnimation on x { from: Ui.dp(36); to: 0; duration: 160; easing.type: Easing.OutCubic }
                NumberAnimation on opacity { from: 0; to: 1; duration: 130 }
            }
        }
        Loader {
            id: hub
            anchors.fill: parent; property string path: ""; property bool backup: false; property var picked: null
            onLoaded: {
                if (item.hasOwnProperty("path")) item.path = path
                item.done.connect(function(file) { if (picked) { var then = picked, t = item.transfer; picked = null; source = ""; if (file) then(file, t) } else if (!file) { source = ""; Core.ask("sent", {}, function() {}) } })
                // The other app has the file, or turned it down. Until then it is only on its way.
                if (item.over) item.over.connect(function(kept) { source = ""; Core.ask("sent", {}, function() {}); if (!kept) window.say(qsTr("Not saved")); else if (backup) window.change("backed") })
            }
        }
        Rectangle {
            id: toast
            property string text: ""; property string label: ""; property var then: null; property bool open: false
            anchors { bottom: parent.bottom; bottomMargin: Ui.dp(72); horizontalCenter: parent.horizontalCenter }
            width: Math.min(parent.width - Ui.dp(32), said.implicitWidth + (undo.visible ? undo.width + Ui.dp(20) : 0) + Ui.dp(40)); height: Math.max(Ui.dp(50), said.height + Ui.dp(24)); radius: Ui.dp(18); color: Ui.ink
            opacity: open ? 1 : 0; visible: opacity > 0; Behavior on opacity { NumberAnimation { duration: 140 } }
            Accessible.role: Accessible.AlertMessage; Accessible.name: text
            T { id: said; x: Ui.dp(20); anchors.verticalCenter: parent.verticalCenter; width: parent.width - Ui.dp(40) - (undo.visible ? undo.width + Ui.dp(20) : 0); text: toast.text; color: Ui.paper }
            Press { id: undo; visible: toast.label !== ""; name: toast.label; width: undoText.implicitWidth; anchors { right: parent.right; rightMargin: Ui.dp(20); verticalCenter: parent.verticalCenter } onClicked: { toast.open = false; if (toast.then) toast.then() }
                T { id: undoText; anchors.verticalCenter: parent.verticalCenter; text: toast.label; color: Ui.paper; font { weight: Font.Medium; underline: true } } }
            Timer { id: away; interval: toast.label ? 8000 : 4000; onTriggered: toast.open = false }
        }
        Rectangle { anchors.fill: parent; color: "#000000"; opacity: sheet.open ? .5 : 0; visible: opacity > 0; Behavior on opacity { NumberAnimation { duration: 140 } } MouseArea { anchors.fill: parent; onClicked: sheet.open = false } }
        Rectangle {
            id: sheet
            property bool open: false; property string title: ""; property string text: ""; property var options: []; property var then: null
            width: Math.min(parent.width, Ui.dp(640)); height: Math.min(parent.height * .8, inner.height + Ui.dp(60)); anchors.horizontalCenter: parent.horizontalCenter
            y: open ? parent.height - height + radius : parent.height + Ui.dp(4); visible: y < parent.height; radius: Ui.dp(26); color: Ui.raised
            Behavior on y { NumberAnimation { duration: 170; easing.type: Easing.OutCubic } }
            Accessible.role: Accessible.Dialog; Accessible.name: title
            MouseArea { anchors.fill: parent }
            Flickable { anchors { fill: parent; bottomMargin: sheet.radius } contentHeight: inner.height + Ui.dp(30); clip: true; boundsBehavior: Flickable.StopAtBounds
                Column { id: inner; x: Ui.dp(24); y: Ui.dp(22); width: parent.width - Ui.dp(48); spacing: Ui.dp(4)
                    T { width: parent.width; text: sheet.title; size: 20; font.weight: Font.Medium; bottomPadding: Ui.dp(6) }
                    T { width: parent.width; text: sheet.text; visible: text !== ""; soft: true }
                    Repeater { model: sheet.options; Row2 { text: modelData.label; value: modelData.value || ""; onClicked: { sheet.open = false; sheet.then(modelData.id) } } } } }
        }
    }
}
