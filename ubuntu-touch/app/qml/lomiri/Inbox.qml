import QtQuick 2.12
import Lomiri.Content 1.3

Connections {
    target: ContentHub
    function take(transfer) { if (transfer.state !== ContentTransfer.Charged || !transfer.items.length) return; window.push("Files", {}); for (var i = 0; i < transfer.items.length; ++i) desk.take(Phone.path(transfer.items[i].url)) }
    onImportRequested: take(transfer)
    onShareRequested: take(transfer)
}
