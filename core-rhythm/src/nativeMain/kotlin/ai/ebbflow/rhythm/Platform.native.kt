package ai.ebbflow.rhythm

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread

// iPhone and any other native build: everything in plain Kotlin.

internal actual fun newSha256(): Hash = PureHash()
internal actual fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray = PureHash.hmac(key, data)
internal actual fun sealBytes(key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray = PureSeal.seal(key, nonce, data, length)
internal actual fun openBytes(key: ByteArray, nonce: ByteArray, data: ByteArray, length: Int): ByteArray? = PureSeal.open(key, nonce, data, length)
internal actual fun zipReader(source: ByteSource): ZipReader = PureZipReader(source)
internal actual fun zipWriter(sink: ByteSink): ZipWriter = PureZipWriter(sink)

@OptIn(ExperimentalForeignApi::class)
internal actual fun randomBytes(n: Int): ByteArray {
    val out = ByteArray(n)
    if (n == 0) return out
    val file = checkNotNull(fopen("/dev/urandom", "rb")) { "no source of random numbers" }
    val got = try { out.usePinned { fread(it.addressOf(0), 1.convert(), n.convert(), file).toInt() } } finally { fclose(file) }
    check(got == n) { "no source of random numbers" }
    return out
}
