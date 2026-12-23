package ai.ebbflow.rhythm

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64

class AgeTest {
    private val pass = "correct horse".toCharArray()
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun lock(data: ByteArray, work: Int = 10): ByteArray =
        ByteArrayOutputStream().also { out -> Age.encrypt(out, pass, work).use { it.write(data) } }.toByteArray()
    private fun open(file: ByteArray, with: CharArray = pass) = Age.decrypt(file.inputStream(), with).readBytes()

    @Test fun scryptMatchesItsPublishedVectors() {
        // RFC 7914, section 12.
        assertEquals("77d6576238657b203b19ca42c18a0497f16b4844e3074ae8dfdffa3fede21442fcd0069ded0948f8326a753a0fc81f17e8d3e0fb2e0d3628cf35e20c38d18906",
            hex(Scrypt.derive(ByteArray(0), ByteArray(0), 16, 1, 1, 64)))
        assertEquals("fdbabe1c9d3472007856e7190d01e9fe7c6ad7cbc8237830e77376634b3731622eaf30d92e22a3886ff109279d9830dac727afb94a83ee6d8360cbdfa2cc0640",
            hex(Scrypt.derive("password".toByteArray(), "NaCl".toByteArray(), 1024, 8, 16, 64)))
    }

    @Test fun opensAFileMadeElsewhere() {
        // Put together with Python's own scrypt and ChaCha20, and checked with pyrage, which wraps the Rust age library.
        val file = Base64.getDecoder().decode("YWdlLWVuY3J5cHRpb24ub3JnL3YxCi0+IHNjcnlwdCBFQkVTRXhRVkZoY1lHUm9iSEIwZUh3IDEwCi96STh6VTJqR3JQQzVXRkhuS3E2YzZFSE1sVGhVeVZRSlArNnRaYkZ5UTgKLS0tIEJsc0ZJWGw2UnhrZ2RDempjd0VuTU9NcmFaUVJBd0NMRnl6RjRuTW9oUTgKICEiIyQlJicoKSorLC0uLzTqrUALEgrAPSV3JCq6hN2r5LdeJy0hChnFQNuDDWJ1Bw==")
        assertEquals("find your rhythm\n", String(open(file)))
    }

    @Test fun roundTripsAtEveryChunkEdge() {
        for (size in listOf(0, 1, 65_535, 65_536, 65_537, 131_072, 200_000)) {
            val data = ByteArray(size) { (it * 31).toByte() }
            assertArrayEquals("size $size", data, open(lock(data, 4)))
        }
    }

    @Test fun aWrongPassphraseIsNotADamagedFile() {
        assertThrows(Age.WrongPassphrase::class.java) { open(lock("x".toByteArray()), "wrong".toCharArray()) }
    }

    @Test fun changedOrCutFilesAreNoticed() {
        val file = lock(ByteArray(150_000), 4)
        val flipped = file.clone().also { it[it.size - 5] = (it[it.size - 5] + 1).toByte() }
        assertThrows(Age.Damaged::class.java) { open(flipped) }
        assertThrows(Age.Damaged::class.java) { open(file.copyOf(file.size - 1)) }
        // Cut exactly between two chunks: only the last-chunk mark can tell.
        val headerAndNonce = file.size - (150_000 + 3 * 16)
        assertThrows(Age.Damaged::class.java) { open(file.copyOf(headerAndNonce + 65_552)) }
        assertThrows(Age.Damaged::class.java) { open("not a backup".toByteArray()) }
    }
}
