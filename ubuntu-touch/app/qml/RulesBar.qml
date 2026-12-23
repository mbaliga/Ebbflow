import QtQuick 2.12
import "."

// What a change to the rules would do to the last three months, before it is kept.
Column {
    id: bar
    property var draft: null   // null: nothing changed
    property var seen: null
    signal kept
    signal dropped
    width: parent.width; visible: draft !== null
    onDraftChanged: { seen = null; if (draft) { var asked = draft; window.ask("preview", { rules: draft }, function(x) { if (asked === draft) seen = x.changes }) } }
    Section { text: qsTr("Last 90 days") }
    T { visible: bar.seen !== null && bar.seen.length === 0; soft: true; text: qsTr("No change") }
    Repeater { model: bar.seen || []; Row2 { enabled: false; opacity: 1; text: modelData.label; under: qsTr("%1 days").arg(modelData.days); value: modelData.before + "  >  " + modelData.after } }
    Item { width: 1; height: Ui.dp(12) }
    Row { spacing: Ui.dp(28)
        Word { strong: true; text: qsTr("Keep"); onClicked: { var r = bar.draft; bar.draft = null; window.change("rules", { rules: r }, function() { bar.kept() }) } }
        Word { quiet: true; text: qsTr("Undo"); onClicked: { bar.draft = null; bar.dropped() } } }
}
