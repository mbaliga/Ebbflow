import QtQuick 2.12
import "."

// One thing as a river. A press on a stream goes there, one on the band shows what each does, a swipe goes to the next name.
Item {
    id: map
    property var river: null
    property bool lit: false
    property real flat: 1 // how much of its height the river gets
    readonly property real high: width * flat
    property var way: [0, 0] // where the next picture comes from
    signal stream(var s)
    signal band
    signal swipe(int by)
    height: river ? high * river.tall : 0
    clip: true
    onRiverChanged: {
        if (now.figure && river && now.shown !== river.id && (way[0] || way[1])) { was.height = now.height; was.figure = now.figure; was.extra = now.extra; move.restart() }
        now.shown = river ? river.id : ""; now.figure = river
    }
    // The picture moves the way the water does: what comes first from above, what follows from below.
    property real gone: 1
    NumberAnimation { id: move; target: map; property: "gone"; from: 0; to: 1; duration: 260; easing.type: Easing.OutCubic; onStopped: was.figure = null }
    Fig { id: was; kind: "river"; width: map.width; visible: map.gone < 1; opacity: 1 - map.gone; x: -map.way[0] * map.width / 3 * map.gone; y: -map.way[1] * map.height / 3 * map.gone; Accessible.ignored: true }
    Fig { id: now; property string shown: ""; accent: "#CCEC75"; kind: "river"; extra: map.lit; width: map.width; height: map.height; opacity: map.gone; x: map.way[0] * map.width / 3 * (1 - map.gone); y: map.way[1] * map.height / 3 * (1 - map.gone); Accessible.ignored: true }
    // Every stream is a button of its own, for the keyboard and the ear.
    Press { id: middle; visible: map.river !== null; name: map.river ? map.river.aloud : ""; onClicked: map.band()
        x: map.river ? Math.min.apply(null, map.river.left) * map.width : 0; width: map.river ? Math.max.apply(null, map.river.right) * map.width - x : 0; y: map.river ? map.river.top * map.high : 0; height: map.river ? (map.river.bottom - map.river.top) * map.high : 0 }
    Repeater {
        model: map.river ? map.river.streams : []
        Press {
            readonly property int far: modelData.run === "in" ? 0 : modelData.run === "out" ? modelData.left.length - 1 : Math.floor(modelData.left.length / 2)
            readonly property real over: modelData.run === "out" ? map.river.bottom : modelData.from
            name: modelData.aloud; onClicked: { middle.forceActiveFocus(); map.stream(modelData) } // this button goes with the picture; the band's stays
            x: Math.max(0, modelData.left[far]) * map.width; width: modelData.right[far] * map.width - x; y: over * map.high; height: ((modelData.run === "in" ? map.river.top : modelData.to) - over) * map.high
        }
    }
    MouseArea {
        anchors.fill: parent; property real from: 0; property bool swiped: false
        onPressed: { from = mouse.x; swiped = false }
        onPositionChanged: if (!swiped && Math.abs(mouse.x - from) > Ui.dp(48)) { swiped = true; map.swipe(mouse.x < from ? 1 : -1) }
        onClicked: { if (swiped || Math.abs(mouse.x - from) > Ui.dp(16)) return; var h = now.hit(mouse.x, mouse.y); if (h === "band") map.band(); else if (h !== "") map.stream(map.river.streams[Number(h)]) }
    }
}
