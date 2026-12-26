import QtQuick 2.12
import QtMultimedia 5.12

// A soft note for each room.
Item {
    function play(i) { var s = notes.itemAt(i); if (s) s.note.play() }
    Repeater { id: notes; model: 4; Item { property alias note: n; SoundEffect { id: n; source: "qrc:/sounds/room" + index + ".wav"; volume: .5 } } }
}
