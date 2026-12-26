package tv.onibi.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import java.util.ArrayDeque

/** No media addresses or credentials in playback history. */
internal class FileProgress(context: Context, owner: String? = TraktClient(context).connectionKey()) {
    private val prefs = context.getSharedPreferences("file_progress_" + (owner ?: "local"), Context.MODE_PRIVATE)
    fun read(id: String) = prefs.getLong(id,0L)
    fun mark(id: String)=prefs.getInt("episode/$id",0)
    fun save(id: String,position: Long,duration: Long,episode: Boolean=false) {
        if (duration <= 0 || position < 0) return
        val edit = prefs.edit()
        if (position < 5000 || position >= duration * 0.95) edit.remove(id)
        else {
            val keys = prefs.all.keys.filterNot { it.startsWith("episode/") }
            if (keys.size >= 400 && id !in keys) edit.remove(keys.first())
            edit.putLong(id,position)
        }
        if (episode) {
            val key="episode/$id"
            val keys=prefs.all.keys.filter { it.startsWith("episode/") }
            if (keys.size>=400 && key !in keys) edit.remove(keys.first())
            when {
                position>=duration*.95 -> edit.putInt(key,100)
                position<5000 -> edit.remove(key)
                else -> edit.putInt(key,(position.toDouble()*100/duration).toInt().coerceIn(1,94))
            }
        }
        edit.apply()
    }
}

internal fun Intent.resumeFile(context: Context, key: String): Intent {
    val id = opaque(key)
    return putExtra("file_id",id).putExtra("file_start",FileProgress(context).read(id))
}

internal class LocalFilesActivity : ServiceScreen() {
    private data class Node(val name: String, val uri: Uri, val folder: Boolean)
    private data class Location(val root: Uri,val folder: Node,val offset: Int)
    private val parents = ArrayDeque<Location>()
    private var here: Location? = null
    private var entries = emptyList<Node>()
    private val formats = setOf("mkv","mp4","mov","avi","m4v","ts","m2ts","webm","mpeg","mpg","3gp","flv")
    private val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    private var indexed = false
    private val videoPermission get() = DeviceVideos.permission
    private var scan: android.os.CancellationSignal? = null

    private fun deviceVideos() {
        if (checkSelfPermission(videoPermission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            AlertDialog.Builder(this).setTitle("Browse videos on this device?")
                .setMessage("Onibi needs read access to list videos indexed by the device. On older devices this permission also covers other storage. You can open a single file instead.")
                .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                .setPositiveButton("Continue") { _,_ -> requestPermissions(arrayOf(videoPermission),501) }.show()
            return
        }
        readIndex()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>,grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if (requestCode != 501) return
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) readIndex()
        else message("No video access. Single files and network links are still available.")
    }

    private fun readIndex() {
        load("Reading indexed videos…",{
            val base = android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val columns = arrayOf(android.provider.MediaStore.MediaColumns._ID,OpenableColumns.DISPLAY_NAME)
            val cursor = contentResolver.query(base,columns,null,null,"date_added DESC")
                ?: throw ServiceError("The device has no video index.")
            val videos = mutableListOf<Node>()
            cursor.use {
                while (videos.size < 5000 && it.moveToNext()) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val uri = android.content.ContentUris.withAppendedId(base,it.getLong(0))
                    videos.add(Node(it.getString(1)?.take(180) ?: "Video",uri,false))
                }
            }
            videos
        }) { list ->
            indexed = true
            entries = list
            showVideos(0)
        }
    }

    private fun showVideos(start: Int) {
        screen("Device videos","Newest first   ·   ${entries.size} videos   ·   Up to 5,000 indexed items") {
            if (entries.isEmpty()) note("No indexed videos found. Try opening a single file or folder.")
            if (start>0) action("Previous videos") { showVideos(start-40) }
            for (node in entries.drop(start).take(40)) action(node.name,opaque(node.uri.toString())) { open(node) }
            if (start+40 < entries.size) action("More videos") { showVideos(start+40) }
            action("Files and folders") { home() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        home()
    }
    private fun pick(folder: Boolean) {
        val intent = if (folder) Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            else Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("video/*")
        runCatching { startActivityForResult(intent.addFlags(read or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),if (folder) 2 else 1) }
            .onFailure { message("No document picker found. Try browsing indexed videos or entering a network address.") }
    }
    private fun title(uri: Uri, fallback: String) = runCatching {
        contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
            if (it.moveToFirst()) it.getString(0)?.take(150) else null
        }
    }.getOrNull() ?: fallback
    private fun home() {
        here = null
        indexed = false
        parents.clear()
        entries = emptyList()
        val folders = contentResolver.persistedUriPermissions.filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        screen("Files and folders","Open a video or give Onibi access to a folder with the system picker. Folder support depends on Fire OS.") {
            action("Open video") { pick(false) }
            action("Add folder") { pick(true) }
            action("Browse videos indexed by this device") { deviceVideos() }
            for ((index,grant) in folders.withIndex()) {
                val tree = grant.uri
                val name = DocumentsContract.getTreeDocumentId(tree).substringAfterLast(':').substringAfterLast('/')
                    .ifBlank { "Folder ${index+1}" }
                action("Folder   ·   $name",opaque(tree.toString())) {
                    AlertDialog.Builder(this@LocalFilesActivity).setTitle(name).setOnKeyListener(RemoteGuard())
                        .setPositiveButton("Browse") { _,_ -> openRoot(tree) }
                        .setNegativeButton("Back",null).setNeutralButton("Forget") { _,_ ->
                            FolderVideos.remove(tree)
                            runCatching { contentResolver.releasePersistableUriPermission(tree,read) }
                            home()
                        }.show()
                }
                val count = FolderVideos.count(tree)
                val caption = if (count==null) "Scan for title searches" else "Rescan   ·   $count videos"
                action("$caption   ·   $name","scan:${opaque(tree.toString())}") {
                    AlertDialog.Builder(this@LocalFilesActivity).setTitle("Include $name in title searches?")
                        .setMessage("Read names and sizes from this folder and its subfolders. The list stays in memory until Onibi closes. A network folder may contact its server.")
                        .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                        .setPositiveButton("Scan") { _,_ ->
                            val signal = android.os.CancellationSignal()
                            scan = signal
                            load("Scanning folder…  ·  Back cancels",{ FolderVideos.scan(applicationContext,tree,name,signal) }) {
                                scan = null
                                home()
                                message("$it videos in this folder. Enable Selected folders in Sources and libraries to include them.")
                            }
                        }.show()
                }
                if (count!=null) action("Remove $name from title searches") { FolderVideos.remove(tree); home() }
            }
            note("For a home media server, enter a direct video or HLS address. Use HTTPS when possible.")
            val link = field("HTTP or HTTPS address",privateValue=true).apply { isSaveEnabled=false }
            action("Play network video") {
                val value = link.text.toString().trim()
                if (runCatching { OnibiHttp.parseUrl(value) }.isFailure) message("Enter a valid HTTP or HTTPS address.")
                else {
                    link.text.clear()
                    startActivity(playbackIntent("Network video","",value).resumeFile(this@LocalFilesActivity,"network/$value"))
                }
            }
            action("Back") { finish() }
        }
    }
    @Deprecated("Activity result")
    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        val uri = data?.data?.takeIf { resultCode == RESULT_OK && it.scheme == "content" } ?: return
        if (requestCode == 2 && DocumentsContract.isTreeUri(uri)) {
            runCatching { contentResolver.takePersistableUriPermission(uri,read) }
            openRoot(uri)
        } else if (requestCode == 1) {
            load("Reading video…",{ title(uri,"Video") }) { open(Node(it,uri,false)) }
        }
    }
    private fun openRoot(tree: Uri) {
        val id = DocumentsContract.getTreeDocumentId(tree)
        val folder = Node(id.substringAfterLast('/').takeLast(80), DocumentsContract.buildDocumentUriUsingTree(tree,id),true)
        browse(Location(tree,folder,0))
    }
    private fun open(node: Node) {
        if (indexed &&
            checkSelfPermission(videoPermission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            home()
            message("Choose a video again to renew access.")
            return
        }
        val request = playbackIntent(node.name,"Local video",node.uri.toString())
            .putExtra("local_document",true).resumeFile(this,"document/${node.uri}")
        val start = request.getLongExtra("file_start",0)
        if (start == 0L) startActivity(request)
        else AlertDialog.Builder(this).setOnKeyListener(RemoteGuard()).setTitle(node.name)
            .setPositiveButton("Resume at ${start/60000} min") { _,_ -> startActivity(request) }
            .setNeutralButton("Start over") { _,_ -> startActivity(request.putExtra("file_start",0L)) }
            .setNegativeButton("Cancel",null).show()
    }
    private fun browse(location: Location, descending: Boolean = false) {
        load("Reading folder…",{
            val root = location.root
            val uri = DocumentsContract.buildChildDocumentsUriUsingTree(root,DocumentsContract.getDocumentId(location.folder.uri))
            val projection = arrayOf(Document.COLUMN_DOCUMENT_ID,Document.COLUMN_DISPLAY_NAME,Document.COLUMN_MIME_TYPE)
            val items = mutableListOf<Node>()
            val cursor = contentResolver.query(uri,projection,null,null,null) ?: throw ServiceError("This folder is unavailable.")
            cursor.use {
                while (it.moveToNext()) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val mime = it.getString(2).orEmpty()
                    val folder = mime == Document.MIME_TYPE_DIR
                    val name = it.getString(1)?.take(180) ?: continue
                    if (!folder && !mime.startsWith("video/") && name.substringAfterLast('.').lowercase() !in formats) continue
                    if (items.size >= 5000) throw ServiceError("Open a smaller folder with fewer than 5,000 items.")
                    val id = it.getString(0) ?: continue
                    items += Node(name,DocumentsContract.buildDocumentUriUsingTree(root,id),folder)
                }
            }
            items.sortedWith(compareByDescending<Node> { it.folder }.thenBy { it.name.lowercase() })
        }) {
            if (descending) here?.let { previous -> parents.addLast(previous) }
            here = location
            entries = it
            render(location.offset)
        }
    }
    private fun render(offset: Int) {
        val location = here ?: return
        val start = if (offset in entries.indices) offset else 0
        here = location.copy(offset=start)
        screen(location.folder.name,"${entries.size} folders and videos") {
            if (start > 0) action("Previous") { render(start-40) }
            for (node in entries.drop(start).take(40)) {
                action((if (node.folder) "Folder   ·   " else "") + node.name,opaque(node.uri.toString())) {
                    if (node.folder) browse(Location(location.root,node,0),true) else open(node)
                }
            }
            if (entries.size > start+40) action("More") { render(start+40) }
            action("Up one level") { up() }
        }
    }
    private fun up() {
        if (parents.isEmpty()) home() else browse(parents.removeLast())
    }
    private fun cancelScan() {
        scan?.cancel()
        scan = null
    }
    override fun onStop() {
        if (scan!=null) {
            cancelScan()
            cancelRequest()
            message("Scan stopped.")
        }
        super.onStop()
    }
    @Deprecated("Fire TV Back")
    override fun onBackPressed() {
        cancelScan()
        if (cancelRequest()) { message(""); return }
        if (indexed) home() else if (here == null) finish() else up()
    }
}
