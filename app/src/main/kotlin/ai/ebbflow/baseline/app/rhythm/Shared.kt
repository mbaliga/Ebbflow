package ai.ebbflow.baseline.app.rhythm

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import kotlinx.coroutines.runBlocking

/**
 * The person's normal and links, for the apps they switched on under Sharing and nobody else. Android itself
 * says which app is asking. One row, one column `json`; no readings, and nothing can be written.
 *
 * `content://xyz.mdhv.ebbflow.shared/normal` is a Baseline file (baseline/1); `/links` is a list of links.
 */
class Shared : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val out = MatrixCursor(arrayOf("json")); val who = callingPackage ?: return out; val what = uri.lastPathSegment ?: return out
        val app = context?.applicationContext ?: return out
        runBlocking { RhythmRepository.get(app).shared(who, what) }?.let { out.addRow(arrayOf(it)) }
        out.setNotificationUri(app.contentResolver, uri)
        return out
    }

    override fun getType(uri: Uri): String = "vnd.android.cursor.item/vnd.ebbflow.json"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

    companion object {
        const val NORMAL = "normal"
        const val LINKS = "links"
        const val PERMISSION = "xyz.mdhv.ebbflow.permission.READ_NORMAL"
        private const val AUTHORITY = "xyz.mdhv.ebbflow.shared"

        fun changed(context: Context) = listOf(NORMAL, LINKS).forEach { context.contentResolver.notifyChange(Uri.parse("content://$AUTHORITY/$it"), null) }

        /** Apps on this phone, of those Ebbflow may see, that ask for the permission. */
        fun readers(context: Context): List<Pair<String, String>> = context.packageManager.run {
            getPackagesHoldingPermissions(arrayOf(PERMISSION), 0).filter { it.packageName != context.packageName }.map { it.packageName to (it.applicationInfo?.let(::getApplicationLabel)?.toString() ?: it.packageName) }.sortedBy { it.second }
        }
    }
}
