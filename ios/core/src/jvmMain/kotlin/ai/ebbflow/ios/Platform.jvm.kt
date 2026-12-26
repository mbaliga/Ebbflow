package ai.ebbflow.ios

import ai.ebbflow.rhythm.asByteSink
import ai.ebbflow.rhythm.asByteSource
import java.io.File

// Only the tests run on Java.
internal actual fun fileIn(path: String) = File(path).inputStream().asByteSource()
internal actual fun fileOut(path: String) = File(path).outputStream().buffered().asByteSink()
internal actual fun sqlAt(path: String): Sql = JdbcSql(path)
