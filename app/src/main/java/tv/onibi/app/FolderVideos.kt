package tv.onibi.app

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.util.ArrayDeque
import java.util.UUID

/** A viewer starts a scan for a single granted tree. Searches only read completed in-memory lists. */
internal object FolderVideos {
    private data class Directory(val id: String,val names: List<String>,val depth: Int)
    private data class File(val id: String,val name: String,val bytes: Long?,val parent: String)
    private class Snapshot(val tree: Uri,val files: List<File>,val token: String=UUID.randomUUID().toString())
    private val lists = linkedMapOf<Uri,Snapshot>()
    private val extensions = setOf("mp4","m4v","mkv","mov","webm","avi","ts")
    private const val TOO_LARGE = "Choose a smaller folder. Onibi kept the previous scan."

    private fun granted(c: Context,tree: Uri) = c.contentResolver.persistedUriPermissions.any {
        it.isReadPermission && it.uri==tree && DocumentsContract.isTreeUri(it.uri)
    }

    @Synchronized private fun active(c: Context): List<Snapshot> {
        if (lists.isEmpty()) return emptyList()
        val available = c.contentResolver.persistedUriPermissions.filter { it.isReadPermission }.map { it.uri }.toSet()
        lists.keys.retainAll(available)
        return lists.values.toList()
    }

    fun ready(c: Context) = runCatching { active(c).isNotEmpty() }.getOrDefault(false)
    @Synchronized fun count(tree: Uri) = lists[tree]?.files?.size
    @Synchronized fun remove(tree: Uri) { lists.remove(tree) }

    fun scan(c: Context,tree: Uri,rootName: String,signal: CancellationSignal): Int {
        if (!granted(c,tree)) throw ServiceError("Choose this folder again to grant read access.")
        val end = SystemClock.elapsedRealtime()+30000L
        val files = mutableListOf<File>()
        val seen = mutableSetOf<String>()
        val queue = ArrayDeque<Directory>()
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        queue.addLast(Directory(rootId,listOf(rootName.take(150)),0))
        seen.add(rootId)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,Document.COLUMN_SIZE)
        fun checkScan() {
            signal.throwIfCanceled()
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            if (SystemClock.elapsedRealtime()>=end) throw ServiceError("Folder scan timed out. Try a smaller folder.")
        }
        var directories = 0
        while (queue.isNotEmpty()) {
            checkScan()
            val folder = queue.removeFirst()
            if (++directories>150 || folder.depth>6) throw ServiceError(TOO_LARGE)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,folder.id)
            val cursor = c.contentResolver.query(children,columns,null,null,null,signal)
                ?: throw ServiceError("Couldn’t read a folder. Check access and try again.")
            cursor.use {
                if (it.extras.getBoolean(DocumentsContract.EXTRA_LOADING,false))
                    throw ServiceError("Folder information is still loading. Browse the folder first.")
                while (it.moveToNext()) {
                    checkScan()
                    val id = it.getString(0)?.takeIf { value -> value.length in 1..1024 } ?: continue
                    if (!seen.add(id)) continue
                    if (seen.size>5000) throw ServiceError(TOO_LARGE)
                    val name = it.getString(1)?.takeIf { value -> value.length in 1..400 } ?: continue
                    if (it.getString(2)==Document.MIME_TYPE_DIR) {
                        queue.addLast(Directory(id,(folder.names+name).takeLast(2),folder.depth+1))
                    } else if (name.substringAfterLast('.').lowercase() in extensions) {
                        if (files.size>=2000) throw ServiceError(TOO_LARGE)
                        files.add(File(id,name,if (it.isNull(3)) null else it.getLong(3).takeIf { bytes -> bytes>0 },folder.names.joinToString(" ")))
                    }
                }
            }
        }
        synchronized(this) {
            checkScan()
            if (!granted(c,tree)) throw ServiceError("Folder access was removed.")
            if (lists.size>=3 && tree !in lists) throw ServiceError("Remove one of the three included folders first.")
            lists[tree] = Snapshot(tree,files)
        }
        return files.size
    }

    fun lookup(c: Context,t: PlaybackTitle): SourceResult {
        val query = searchText(Edition.name(t))
        if (query.isEmpty()) return SourceResult(DiscoveryState.EMPTY)
        fun related(text: String): Boolean {
            val normalized = " "+searchText(text)+" "
            return " $query " in normalized || " ${t.imdbId} " in normalized
        }
        val hits = mutableListOf<StreamChoice>()
        for (set in active(c)) for (file in set.files) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val named = related(file.name)
            if (!named && !related(file.parent)) continue
            val match = FileEvidence.match(t,file.parent,TorBoxFile(0,file.name,file.bytes ?: 0)) ?: continue
            val uri = DocumentsContract.buildDocumentUriUsingTree(set.tree,file.id)
            // Parent folders can suggest a title but cannot identify the edition of an unnamed file.
            val proof = if (named) match else Match.UNKNOWN
            hits += StreamChoice("Folder",file.name,StreamSources.pixels(file.name),null,null,SourceRegistry.FOLDERS,
                fileName=file.name,match=proof,bytes=file.bytes,document=uri.toString(),owner=set.token)
            if (hits.size==40) return SourceResult(DiscoveryState.FOUND,hits)
        }
        return SourceResult(DiscoveryState.EMPTY,hits)
    }

    /** A stale row, changed document, or revoked grant must send the viewer back to the picker. */
    fun resolve(c: Context,s: StreamChoice): String? {
        val uri = s.document?.let(Uri::parse) ?: return null
        val set = active(c).singleOrNull { it.token==s.owner } ?: return null
        val id = DocumentsContract.getDocumentId(uri)
        if (uri!=DocumentsContract.buildDocumentUriUsingTree(set.tree,id)) return null
        val file = set.files.singleOrNull { it.id==id && it.name==s.fileName && it.bytes==s.bytes } ?: return null
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_SIZE,Document.COLUMN_MIME_TYPE)
        val valid = c.contentResolver.query(uri,columns,null,null,null)?.use {
            it.moveToFirst() && it.getString(0)==id && it.getString(1)==file.name &&
                (if (it.isNull(2)) null else it.getLong(2).takeIf { value -> value>0 })==file.bytes && it.getString(3)!=Document.MIME_TYPE_DIR
        }
        return s.document.takeIf { valid==true && set in active(c) }
    }
}
