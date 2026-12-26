import QtQuick 2.12
import "."

// The last four weeks of one habit, a line a day.
Page {
    id: page
    property var h: null
    property var d: null
    title: h ? h.label : ""
    function reload() { window.ask("habit.days", { id: h.id }, function(x) { if (!page) return; d = x }) }
    Repeater { model: page.d ? page.d.days : []; Row2 { text: modelData.date; value: !modelData.known ? "" : modelData.how === "done" || modelData.how === "automatic" ? (modelData.value > 0 ? qsTr("Done") : "–") : modelData.text; enabled: modelData.how !== "automatic"; onClicked: window.past(page.h, modelData.day) } }
}
