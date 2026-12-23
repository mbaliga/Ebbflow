import QtQuick 2.12
import Lomiri.Content 1.3

// Hands one file to the app the person picks: a file manager, a cloud folder, a mail.
Item {
    id: send
    property string path: ""
    signal done(string file)
    Component { id: item; ContentItem {} }
    ContentPeerPicker {
        anchors.fill: parent; showTitle: true; contentType: ContentType.All; handler: ContentHandler.Destination
        onPeerSelected: { var t = peer.request(); if (t) { t.items = [item.createObject(send, { url: "file://" + send.path })]; t.state = ContentTransfer.Charged } send.done(t ? send.path : "") }
        onCancelPressed: send.done("")
    }
}
