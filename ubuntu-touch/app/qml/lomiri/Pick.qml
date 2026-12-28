import QtQuick 2.12
import Lomiri.Content 1.3

// Asks another app on the phone for a file. Nothing is seen but the file that was picked.
Item {
    id: pick
    property var transfer: null
    signal done(string file)
    ContentPeerPicker {
        anchors.fill: parent; showTitle: true; contentType: ContentType.All; handler: ContentHandler.Source
        onPeerSelected: { peer.selectionType = ContentTransfer.Single; pick.transfer = peer.request() }
        onCancelPressed: pick.done("")
    }
    Connections {
        target: pick.transfer
        onStateChanged: {
            if (pick.transfer.state === ContentTransfer.Charged) { var file = pick.transfer.items.length ? Phone.path(pick.transfer.items[0].url) : ""; pick.done(file) }
            else if (pick.transfer.state === ContentTransfer.Aborted) pick.done("")
        }
    }
}
