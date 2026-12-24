package com.wetube.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Keeps saved files in a folder the user chose (SD card, USB drive, any folder) playable.
 *
 * Android only lets the app read such a folder while it holds the folder's permission. That permission can be
 * lost (ChromeOS drops it when a drive is unplugged or the folder is re-shared, and older versions let it go when
 * another folder was chosen). Then playing a saved file fails with "Permission Denial". This finds the files
 * again through any folder the app can still read, and otherwise asks the user to choose the folder again.
 */
object FolderAccess {
    private val _needed = MutableStateFlow(false)
    /** True while the app should ask the user to choose the downloads folder again. */
    val needed: StateFlow<Boolean> = _needed

    /** Old address → new address of files found again in this session (for items already in the player queue). */
    private val relinked = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun request() { _needed.value = true }
    fun dismiss() { _needed.value = false }

    /** The folder to open the picker in: the one whose permission was lost, when known. */
    fun hintFolder(context: Context): Uri? =
        Settings.lostTree ?: LibraryStore.downloads.value.asSequence()
            .mapNotNull { Uri.parse(it.uri).takeIf { u -> isTreeDoc(u) && resolve(context, it.uri) == null } }
            .firstOrNull()?.let { runCatching { DocumentsContract.buildTreeDocumentUri(it.authority, DocumentsContract.getTreeDocumentId(it)) }.getOrNull() }

    private fun isTreeDoc(u: Uri) = u.scheme == "content" && runCatching { DocumentsContract.isTreeUri(u) }.getOrDefault(false)

    /**
     * Folder permissions, asked from Android at most every 2 seconds: a long list of saved episodes is checked
     * one by one when it starts playing, and asking for each one froze the screen for a moment.
     */
    @Volatile private var grantsCache: Pair<Long, List<Uri>>? = null

    /** Call after taking or releasing a folder permission. */
    fun forgetGrants() { grantsCache = null }

    private fun treeGrants(context: Context): List<Uri> {
        val now = android.os.SystemClock.elapsedRealtime()
        grantsCache?.let { (t, list) -> if (now - t < 2_000) return list }
        return context.contentResolver.persistedUriPermissions
            .filter { it.isReadPermission && isTreeDoc(it.uri) }.map { it.uri }
            .also { grantsCache = now to it }
    }

    /** True when the document [docId] is the folder [treeId] or inside it. */
    private fun inside(treeId: String, docId: String) =
        docId == treeId || (treeId.endsWith(":") && docId.startsWith(treeId)) || docId.startsWith("$treeId/")

    /**
     * The address to read a saved file from now: [uriString] itself when the app may read it, the same file
     * through another folder the app holds when that works, or null when the permission is lost.
     * Plain files (inside the app) are returned as they are.
     */
    fun resolve(context: Context, uriString: String): Uri? {
        val uri = Uri.parse(relinked[uriString] ?: uriString)
        if (!isTreeDoc(uri)) return uri
        val treeId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return uri
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return uri
        val grants = treeGrants(context).filter { it.authority == uri.authority }
        if (grants.any { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() == treeId }) return uri
        val tree = grants.firstOrNull { g ->
            runCatching { DocumentsContract.getTreeDocumentId(g) }.getOrNull()?.let { inside(it, docId) } == true
        } ?: return null
        return DocumentsContract.buildDocumentUriUsingTree(tree, docId)
    }

    /**
     * Every address the app could use to reach the file [uri] through a folder permission it still holds
     * (used to delete a file whose own address was refused).
     */
    fun addressesOf(context: Context, uri: Uri): List<Uri> {
        if (!isTreeDoc(uri)) return emptyList()
        val docId = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return emptyList()
        forgetGrants()
        return context.contentResolver.persistedUriPermissions
            .filter { it.isWritePermission && isTreeDoc(it.uri) && it.uri.authority == uri.authority }
            .mapNotNull { g ->
                val treeId = runCatching { DocumentsContract.getTreeDocumentId(g.uri) }.getOrNull() ?: return@mapNotNull null
                if (inside(treeId, docId)) DocumentsContract.buildDocumentUriUsingTree(g.uri, docId) else null
            }
    }

    /**
     * Run when the app opens: points saved files at an address the app can read, and asks for the folder
     * again when some files (or the chosen save folder) can no longer be reached. Returns how many are lost.
     */
    fun check(context: Context): Int {
        val lost = relinkAll(context)
        if (lost > 0 || Settings.lostTree != null) request()
        return lost
    }

    /** Updates the saved files that can be reached through another folder; returns how many cannot. */
    private fun relinkAll(context: Context): Int {
        var lost = 0
        LibraryStore.downloads.value.forEach { d ->
            val now = resolve(context, d.uri)
            when {
                now == null -> lost++
                now.toString() != d.uri -> relink(d.id, d.uri, now.toString())
            }
        }
        return lost
    }

    private fun relink(id: String, old: String, new: String) {
        relinked[old] = new
        LibraryStore.relinkDownload(id, new)
        LibraryStore.relinkLocal(old, new)
    }

    /**
     * The user chose [tree] again after the permission was lost. Keeps its permission, makes it the save folder
     * again when the old one was lost, and finds the saved files in it (by place, or by file name when the
     * drive's name changed). Blocking. Returns how many saved files are still missing.
     */
    fun regrant(context: Context, tree: Uri): Int {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(tree, flags) }
            .onFailure { context.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        forgetGrants()
        if (Settings.lostTree != null && Settings.saveTree.value == null) runCatching { Settings.setSaveTree(context, tree) }
        relinkAll(context)
        // Files still out of reach: look for them by name in the chosen folder (and one level below).
        val missing = LibraryStore.downloads.value.filter { resolve(context, it.uri) == null }
        if (missing.isNotEmpty()) {
            val byName = listNames(context, tree)
            missing.forEach { d -> byName[d.displayName]?.let { relink(d.id, d.uri, it.toString()) } }
        }
        val left = LibraryStore.downloads.value.count { resolve(context, it.uri) == null }
        if (left == 0) dismiss()
        releaseUnused(context)
        return left
    }

    /** File name → address, for files in [tree] and in the folders right inside it. */
    private fun listNames(context: Context, tree: Uri): Map<String, Uri> {
        val out = HashMap<String, Uri>()
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return out
        fun scan(parentId: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            runCatching {
                context.contentResolver.query(children, arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                ), null, null, null)?.use { c ->
                    val dirs = ArrayList<String>()
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) dirs += id
                        else out.putIfAbsent(name, DocumentsContract.buildDocumentUriUsingTree(tree, id))
                    }
                    if (depth > 0) dirs.forEach { scan(it, depth - 1) }
                }
            }
        }
        scan(rootId, 1)
        return out
    }

    /** Lets go of folders that are neither the save folder nor hold any saved file. */
    fun releaseUnused(context: Context) {
        val keep = HashSet<String>()
        Settings.saveTree.value?.let { keep += it.toString() }
        val used = LibraryStore.downloads.value.mapNotNull { d ->
            Uri.parse(d.uri).takeIf { isTreeDoc(it) }?.let { u ->
                runCatching { u.authority + "|" + DocumentsContract.getTreeDocumentId(u) }.getOrNull()
            }
        }.toSet()
        context.contentResolver.persistedUriPermissions.forEach { p ->
            val u = p.uri
            if (!isTreeDoc(u) || u.toString() in keep) return@forEach
            val key = runCatching { u.authority + "|" + DocumentsContract.getTreeDocumentId(u) }.getOrNull()
            if (key in used) return@forEach
            runCatching {
                context.contentResolver.releasePersistableUriPermission(u,
                    (if (p.isReadPermission) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                        (if (p.isWritePermission) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0))
            }
        }
        forgetGrants()
    }

    /**
     * True when [e] says the saved file is not there any more (deleted outside the app, or its drive is out).
     * For a file in a chosen folder Android reports this as an IllegalArgumentException that only names the
     * FileNotFoundException in its text, so the text is checked too. A lost permission is not a missing file.
     */
    fun isMissingFile(e: androidx.media3.common.PlaybackException?): Boolean {
        if (e == null || isPermissionError(e)) return false
        if (e.errorCode == androidx.media3.common.PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) return true
        var c: Throwable? = e
        var n = 0
        while (c != null && n++ < 10) {
            if (c is java.io.FileNotFoundException || c.message?.contains("FileNotFoundException") == true) return true
            c = c.cause
        }
        return false
    }

    /** True when [e] (or what caused it) is Android refusing to read a file the app has no permission for. */
    fun isPermissionError(e: Throwable?): Boolean {
        var c = e
        var n = 0
        while (c != null && n++ < 10) {
            if (c is SecurityException || c.message?.contains("Permission Denial", true) == true) return true
            c = c.cause
        }
        return false
    }
}
