import QtQuick 2.12
import Lomiri.Content 1.3

// Hands one file to the app the person picks: a file manager, a cloud folder, a mail.
Item {
    id: send
    property string path: ""
    property var transfer: null
    signal done(string file)   // on its way, or nothing was picked
    signal over(bool kept)     // the other app took it, or did not
    Component { id: item; ContentItem {} }
    ContentPeerPicker {
        id: picker
        anchors.fill: parent; showTitle: true; contentType: ContentType.All; handler: ContentHandler.Destination
        onPeerSelected: { var t = peer.request(); if (!t) return send.done(""); send.transfer = t; t.items = [item.createObject(send, { url: "file://" + send.path })]; t.state = ContentTransfer.Charged; picker.visible = false; send.done(send.path) }
        onCancelPressed: send.done("")
    }
    Connections {
        target: send.transfer
        onStateChanged: { var s = send.transfer.state; if (s === ContentTransfer.Aborted) send.over(false); else if (s === ContentTransfer.Collected || s === ContentTransfer.Finalized) send.over(true) }
    }
}
