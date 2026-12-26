package ai.ebbflow.baseline.app.rhythm

import ai.ebbflow.rhythm.Age
import ai.ebbflow.rhythm.Ledger
import ai.ebbflow.rhythm.asByteSource
import ai.ebbflow.rhythm.decrypt
import ai.ebbflow.rhythm.encrypt
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.KeyStore
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A locked copy of the record, written each day into a folder the person picked.
 *
 * The folder can be anywhere Android's file picker reaches, a synced one included: Ebbflow itself still
 * has no internet permission. The file is locked with the person's passphrase in the published age
 * format, so other tools can open it and nobody without the passphrase can. The last [KEEP] are kept.
 */
class Backup(private val context: Context) {
    private val prefs = context.getSharedPreferences("backup", Context.MODE_PRIVATE)

    data class Status(val on: Boolean, val folder: String?, val lastMs: Long?, val problem: String?)

    fun status() = Status(prefs.contains(K_FOLDER), prefs.getString(K_FOLDER, null)?.let { name(Uri.parse(it)) }, prefs.getLong(K_LAST, 0L).takeIf { it > 0 }, prefs.getString(K_PROBLEM, null))

    suspend fun start(folder: Uri, passphrase: CharArray) = withContext(Dispatchers.IO) {
        context.contentResolver.takePersistableUriPermission(folder, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        prefs.edit().putString(K_FOLDER, folder.toString()).putString(K_PASS, wrap(String(passphrase).toByteArray())).remove(K_PROBLEM).remove(K_LAST).apply()
        BackupWorker.schedule(context)
        run()
    }

    /** Stops writing. The files already in the folder are the person's and stay there. */
    fun stop() {
        prefs.getString(K_FOLDER, null)?.let { f ->
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(f), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        prefs.edit().clear().apply()
        BackupWorker.cancel(context)
    }

    /** Writes one backup now. True when it is in the folder and was opened again to make sure. */
    suspend fun run(): Boolean = one.withLock { withContext(Dispatchers.IO) {
        val folder = prefs.getString(K_FOLDER, null)?.let(Uri::parse) ?: return@withContext false
        val local = File(context.cacheDir, "backup.age"); var made: Uri? = null; var problem = "Not written. Is this phone full?"
        runCatching {
            val pass = String(unwrap(prefs.getString(K_PASS, null) ?: error("no passphrase"))).toCharArray()
            Age.encrypt(local.outputStream().buffered(), pass).use { RhythmRepository.get(context).writeRecord(it, locked = true) }
            // A backup that was never opened is a hope. Open it the way a restore would before it counts.
            Age.decrypt(local.inputStream().buffered(), pass).use { Ledger.check(it.asByteSource()) }
            pass.fill(' '); problem = "Not written. Is the folder still there?"
            val tree = DocumentsContract.buildDocumentUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
            val file = DocumentsContract.createDocument(context.contentResolver, tree, "application/octet-stream", "$PREFIX${LocalDate.now()}-${phone()}-${System.currentTimeMillis() / 1000 % 100_000}$SUFFIX")
                ?: error("the folder did not take the file")
            made = file
            (context.contentResolver.openOutputStream(file) ?: error("the folder did not open the file")).use { out -> local.inputStream().use { it.copyTo(out) } }
            // What counts is the copy in the folder. A copy that differs is no backup, and older ones must not make room for it.
            problem = "The copy in the folder can't be read back"
            if (!context.contentResolver.openInputStream(file).let { it ?: error("the folder did not give the file back") }.use(::sum).contentEquals(local.inputStream().use(::sum)))  error("the copy differs")
            runCatching { tidy(folder, DocumentsContract.getDocumentId(file)) }
        }.onSuccess { prefs.edit().putLong(K_LAST, System.currentTimeMillis()).remove(K_PROBLEM).apply() }
            .onFailure {
                // Half a backup must not stand among the whole ones.
                made?.let { f -> runCatching { DocumentsContract.deleteDocument(context.contentResolver, f) } }
                Log.w(TAG, "Backup not written: ${it.javaClass.simpleName}: ${it.message}")
                prefs.edit().putString(K_PROBLEM, problem).apply()
            }.also { local.delete() }.isSuccess
    } }

    private fun sum(s: InputStream): ByteArray { val d = MessageDigest.getInstance("SHA-256"); val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) return d.digest(); d.update(b, 0, n) } }

    /** A few letters that tell this phone's backups from another's in the same folder. */
    private fun phone(): String { val own = context.getSharedPreferences("phone", Context.MODE_PRIVATE); return own.getString("id", null) ?: java.util.UUID.randomUUID().toString().filter(Char::isLetterOrDigit).take(6).also { own.edit().putString("id", it).apply() } }

    /** Removes this phone's own older backups from the folder. Nothing else in it is touched, another phone's backups least of all. */
    private fun tidy(folder: Uri, made: String) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
        val mine = Regex("^ebbflow-\\d{4}-\\d{2}-\\d{2}-${phone()}-\\d+\\.repo\\.zip\\.age$"); val own = mutableListOf<Triple<String, String, Long>>()
        context.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { c ->
            while (c.moveToNext()) { val n = c.getString(1) ?: continue; if (mine.matches(n)) own += Triple(c.getString(0), n, c.getLong(2)) }
        }
        // By the date in the name: not every folder says when a file was written. The one just made is never among them.
        val today = own.firstOrNull { it.first == made }?.second?.take(18)
        val old = own.filter { it.first != made }.sortedWith(compareByDescending<Triple<String, String, Long>> { it.second.take(18) }.thenByDescending { it.third })
        // One for each of the last days: a few taps in a row must not push the week out.
        val keep = old.filter { it.second.take(18) != today }.distinctBy { it.second.take(18) }.take(KEEP - 1).toSet()
        (old - keep).forEach { (id, _, _) ->
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, DocumentsContract.buildDocumentUriUsingTree(folder, id)) }
        }
    }

    private fun name(folder: Uri): String = DocumentsContract.getTreeDocumentId(folder).substringAfterLast(':').ifBlank { "Top folder" }

    // The passphrase is needed again each day, so it is kept, wrapped by a key that never leaves this phone's keystore.

    private fun key(): SecretKey {
        val store = KeyStore.getInstance(STORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            generateKey()
        }
    }

    private fun wrap(data: ByteArray): String = Cipher.getInstance(GCM).run { init(Cipher.ENCRYPT_MODE, key()); Base64.encodeToString(iv + doFinal(data), Base64.NO_WRAP) }

    private fun unwrap(text: String): ByteArray {
        val all = Base64.decode(text, Base64.NO_WRAP)
        return Cipher.getInstance(GCM).run { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12)); doFinal(all, 12, all.size - 12) }
    }

    companion object {
        /** After everything was deleted: what is made from now on is another record's, and the old files are left alone. */
        fun forgetPhone(context: Context) { context.getSharedPreferences("phone", Context.MODE_PRIVATE).edit().clear().commit() }

        private const val TAG = "Backup"
        /** By hand and by itself at the same time: one after the other, never into the same file. */
        private val one = kotlinx.coroutines.sync.Mutex()
        private const val K_FOLDER = "folder"
        private const val K_PASS = "wrapped"
        private const val K_LAST = "last"
        private const val K_PROBLEM = "problem"
        private const val STORE = "AndroidKeyStore"
        private const val ALIAS = "ebbflow-backup"
        private const val GCM = "AES/GCM/NoPadding"
        const val KEEP = 7
        const val PREFIX = "ebbflow-"
        const val SUFFIX = ".repo.zip.age"
        /** Short enough to remember, long enough that scrypt makes guessing hopeless. */
        const val MIN_PASSPHRASE = 12
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if (Backup(applicationContext).run()) Result.success() else Result.retry()

    companion object {
        private const val NAME = "backup"

        fun schedule(context: Context) = WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<BackupWorker>(24, TimeUnit.HOURS).setInitialDelay(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build())

        fun cancel(context: Context) = WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}
