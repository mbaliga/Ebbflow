import QtQuick 2.12
import QtFeedback 5.0

Item { function play() { tick.start() } HapticsEffect { id: tick; intensity: .3; duration: 8 } }
