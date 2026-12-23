import QtQuick 2.12
import Lomiri.Content 1.3

Connections {
    target: ContentHub
    onImportRequested: { if (transfer.state === ContentTransfer.Charged && transfer.items.length) window.push("Files", { given: Phone.path(transfer.items[0].url) }) }
    onShareRequested: { if (transfer.state === ContentTransfer.Charged && transfer.items.length) window.push("Files", { given: Phone.path(transfer.items[0].url) }) }
}
