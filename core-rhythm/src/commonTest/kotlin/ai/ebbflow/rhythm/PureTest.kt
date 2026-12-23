package ai.ebbflow.rhythm

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The plain Kotlin twins must give the same bytes as the platform's own, on every platform. */
class PureTest {
    private val rnd = Random(3)

    @Test fun sha256MatchesItsPublishedVectors() {
        fun of(s: String) = hex(PureHash().run { update(s.encodeToByteArray()); digest() })
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", of(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", of("abc"))
        assertEquals("cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", of("a".repeat(1_000_000)))
    }

    @Test fun hashesAndSealsAgreeWithThePlatform() {
        for (n in listOf(0, 1, 15, 16, 17, 55, 56, 63, 64, 65, 119, 1000, 65_536)) {
            val data = rnd.nextBytes(n); val key = rnd.nextBytes(32); val nonce = rnd.nextBytes(12)
            assertContentEquals(sha256(data), PureHash().run { update(data); digest() })
            assertContentEquals(hmacSha256(key, data), PureHash.hmac(key, data))
            val sealed = PureSeal.seal(key, nonce, data, n)
            assertContentEquals(sealBytes(key, nonce, data, n), sealed)
            assertContentEquals(data, PureSeal.open(key, nonce, sealed, sealed.size))
            assertNull(PureSeal.open(key, nonce, sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }, sealed.size))
        }
    }

    private fun texts() = listOf("a/one.txt" to ByteArray(0), "two.txt" to "find your rhythm".encodeToByteArray(), "rows.jsonl" to
        buildString { repeat(4000) { appendLine("{\"key\":\"steps\",\"at\":${1_790_000_000_000 + it * 60_000L},\"value\":${rnd.nextInt(200)}}") } }.encodeToByteArray(),
        "noise" to rnd.nextBytes(100_000), "same" to ByteArray(70_000) { 7 })

    private fun read(zip: ZipReader): List<Pair<String, ByteArray>> = buildList { while (true) { val name = zip.next() ?: break; add(name to zip.readAll()) } }

    @Test fun eitherZipOpensTheOther() {
        val files = texts()
        for (write in listOf<(ByteSink) -> ZipWriter>(::PureZipWriter, ::zipWriter)) for (open in listOf<(ByteSource) -> ZipReader>(::PureZipReader, ::zipReader)) {
            val out = BytesOut(); write(out).use { z -> files.forEach { (n, b) -> z.file(n, b) } }
            val back = read(open(BytesIn(out.bytes())))
            assertEquals(files.map { it.first }, back.map { it.first })
            files.zip(back).forEach { (a, b) -> assertContentEquals(a.second, b.second, a.first) }
        }
    }

    @Test fun rowsShrink() { val rows = texts()[2].second; assertTrue(Deflate.pack(rows).size < rows.size / 3) }

    @Test fun aCutOrBentZipIsNoticed() {
        val out = BytesOut(); PureZipWriter(out).use { z -> texts().forEach { (n, b) -> z.file(n, b) } }
        assertFailsWith<CutOff> { read(PureZipReader(BytesIn(out.bytes().copyOf(20_000)))) }
        assertTrue(runCatching { read(PureZipReader(BytesIn(out.bytes().also { it[5000] = (it[5000] + 1).toByte() }))) }.isFailure)
        assertEquals(emptyList(), read(PureZipReader(BytesIn("not a zip at all".encodeToByteArray()))))
    }

    @Test fun lockedFilesOpenAgain() {
        val data = rnd.nextBytes(150_000); val out = BytesOut(); val pass = "correct horse é".toCharArray()
        Age.encrypt(out, pass, 4).use { it.write(data) }
        assertContentEquals(data, Age.decrypt(BytesIn(out.bytes()), pass).readAll())
        assertFailsWith<Age.WrongPassphrase> { Age.decrypt(BytesIn(out.bytes()), "wrong".toCharArray()) }
        assertFailsWith<Age.Damaged> { Age.decrypt(BytesIn(out.bytes().copyOf(100_000)), pass).readAll() }
    }
}
