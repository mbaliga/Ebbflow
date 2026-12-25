import QtQuick 2.12
import Lomiri.Content 1.3

Connections {
    target: ContentHub
    function take(transfer) {
        var files = []; for (var i = 0; i < transfer.items.length; ++i) { var f = Phone.path(transfer.items[i].url); if (f) files.push(f) }
        if (!files.length) { transfer.finalize(); return window.say(Ui.trouble("unknown")) }
        window.push("Files", {}); files.forEach(function(f) { desk.take(f, transfer) })
    }
    onImportRequested: take(transfer)
    onShareRequested: take(transfer)
}
