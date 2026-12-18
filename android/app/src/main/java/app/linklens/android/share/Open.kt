package app.linklens.android.share

import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import app.linklens.android.R

/** Opens received files, or the folder they were saved in, with the apps on the phone. */
object Open {
    private const val EXTERNAL_DOCS = "com.android.externalstorage.documents"

    /** Open one received file with the app that handles its type. */
    fun file(ctx: Context, uriString: String?): Boolean {
        val uri = uriString?.let(Uri::parse) ?: return false
        val type = runCatching { ctx.contentResolver.getType(uri) }.getOrNull() ?: "*/*"
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = start(ctx, view)
        if (!ok) Toast.makeText(ctx, R.string.cannot_open, Toast.LENGTH_SHORT).show()
        return ok
    }

    /**
     * Open Download/LinkLens (or a sub-folder of it) in the phone's file manager. Android has no
     * single "open this folder" intent, so try the system Files app first, then the Downloads app.
     */
    fun folder(ctx: Context, sub: List<String> = emptyList()): Boolean {
        val path = (listOf("Download", "LinkLens") + sub).joinToString("/")
        val docUri = DocumentsContract.buildDocumentUri(EXTERNAL_DOCS, "primary:$path")
        val attempts = listOf(
            // Files app (AOSP DocumentsUI / Files by Google) opened at the folder
            Intent(Intent.ACTION_VIEW).setDataAndType(docUri, DocumentsContract.Document.MIME_TYPE_DIR),
            Intent(Intent.ACTION_VIEW).setDataAndType(docUri, "resource/folder"),
            // Many file managers accept a plain path
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("file:///sdcard/$path"), "resource/folder"),
            // Last resort: the Downloads screen
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS),
        )
        for (i in attempts) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (start(ctx, i)) return true
        }
        Toast.makeText(ctx, ctx.getString(R.string.files_saved_in, path), Toast.LENGTH_LONG).show()
        return false
    }

    private fun start(ctx: Context, i: Intent): Boolean = try {
        ctx.startActivity(i); true
    } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false } catch (e: android.os.FileUriExposedException) { false }
}
