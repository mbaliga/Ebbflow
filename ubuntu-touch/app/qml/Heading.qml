import QtQuick 2.12
import "."

T { size: 13; soft: true; font.weight: Font.Medium; Accessible.role: Accessible.Heading; Accessible.name: text; width: parent ? parent.width : implicitWidth }
