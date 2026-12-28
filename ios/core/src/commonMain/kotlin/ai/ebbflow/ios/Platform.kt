package ai.ebbflow.ios

import ai.ebbflow.rhythm.ByteSink
import ai.ebbflow.rhythm.ByteSource

internal expect fun fileIn(path: String): ByteSource
internal expect fun fileOut(path: String): ByteSink
internal expect fun sqlAt(path: String): Sql
