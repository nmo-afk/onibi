package tv.onibi.app

import android.os.Bundle
import android.os.SystemClock

internal class TorBoxActivity : ServiceScreen() {
    private val client by lazy { TorBoxClient(this) }
    private var grant: DeviceGrant? = null
    private var lastCheck = 0L
    private var library: List<TorBoxItem>? = null
    private var item: TorBoxItem? = null
    private var offset = 0
    private var filter = ""
    private var owner: String? = null
    private var query: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showAccount()
    }

    private fun showAccount() {
        grant = null
        offset = 0
        filter = ""
        library = null
        item = null
        owner = client.owner
        query = null
        if (client.connected) {
            screen("TorBox", "Account saved on this TV") {
                action("Browse TorBox library") {
                    load("Loading your TorBox library…", client::library) {
                        library = it
                        showLibrary()
                    }
                }
                action("Search saved downloads   ·   Torrent, Usenet and web") { searchDownloads() }
                action("Disconnect TorBox") { load("Disconnecting…", client::disconnect) { showAccount() } }
            }
        } else {
            screen("Connect TorBox", "Authorise Onibi on your phone to play files available through TorBox.") {
                action("Get a device code") {
                    load("Requesting a TorBox code…", client::start) {
                        grant = it
                        lastCheck = SystemClock.elapsedRealtime()
                        showCode(it)
                    }
                }
                action("Enter an API key") { showKeyForm() }
            }
        }
    }

    private fun searchDownloads() {
        library = null
        filter = ""
        offset = 0
        query = query.orEmpty()
        screen("Saved downloads","Search up to 50 cached downloads in your account. No new downloads will be added.") {
            val input = field("Title or filename",query.orEmpty())
            action("Search") {
                val text = input.text.toString().trim()
                val account = owner
                if (account==null || client.owner!=account) showAccount()
                else if (TorBoxClient.savedQuery(text).isBlank()) message("Enter a title or filename.")
                else load("Looking for saved videos…",{ client.searchSaved(text,account) }) {
                    query = text
                    library = it
                    showLibrary()
                }
            }
            action("Back to TorBox") { showAccount() }
        }
    }

    private fun showKeyForm() {
        screen("Connect TorBox", "Enter the API key from your TorBox account settings.") {
            val key = field("API key", privateValue = true)
            action("Connect") {
                val value = key.text.toString()
                load("Checking your TorBox connection…", { client.connect(value) }) { showAccount() }
            }
            action("Back to TorBox") { showAccount() }
        }
    }

    private fun showCode(code: DeviceGrant) {
        screen("Authorise TorBox") {
            pairing(code)
            action("Check authorisation") {
                if (SystemClock.elapsedRealtime() - lastCheck < code.interval * 1_000L) {
                    message("Wait a moment before checking again.")
                } else {
                    lastCheck = SystemClock.elapsedRealtime()
                    load("Checking authorisation…", { client.complete(code) }) {
                        if (it) showAccount() else message("Waiting for authorisation. Enter the code on your phone.")
                    }
                }
            }
            action("Cancel") { showAccount() }
        }
    }

    private fun showLibrary(restore: String? = null) {
        item = null
        if (owner==null || owner!=client.owner) return showAccount()
        screen(if (query==null) "TorBox library" else "Saved downloads", "Playable files in your account", restore) {
            if (query!=null) action("Change search") { searchDownloads() }
            val entries = library.orEmpty().filter { entry -> filter.isEmpty() || entry.name.contains(filter,true) ||
                entry.files.any { it.name.contains(filter,true) } }
            val search = field("Find a title or file in this list",filter)
            action("Filter videos   ·   ${entries.size} results","search") {
                offset = 0
                filter = search.text.toString().trim()
                showLibrary(library.orEmpty().firstOrNull { it.name.contains(filter,true) || it.files.any { f -> f.name.contains(filter,true) } }?.key)
            }
            if (filter.isNotEmpty()) action("Clear filter") { filter=""; offset=0; showLibrary() }
            if (entries.isEmpty()) note(if (filter.isEmpty() && query==null) "Your TorBox library has no available videos." else "No matching videos.")
            if (offset>0) action("Previous titles") { offset-=40; showLibrary() }
            for (entry in entries.drop(offset).take(40)) action("${entry.name}   ·   ${entry.kind.label}   ·   ${entry.files.size} videos",entry.key) { showFiles(entry) }
            if (entries.size>offset+40) action("More titles") { offset+=40; showLibrary() }
            action("Back to TorBox") { showAccount() }
        }
    }

    override fun onStop() {
        cancelRequest()
        super.onStop()
    }

    private fun showFiles(entry: TorBoxItem,start: Int = 0) {
        item = entry
        screen(entry.name, "TorBox") {
            if (start>0) action("Previous files") { showFiles(entry,start-40) }
            for (file in entry.files.drop(start).take(40)) {
                val size = if (file.bytes > 0) "   ·   ${file.bytes/1048576} MB" else ""
                action(file.name + size, "file:${file.id}") {
                    val account = owner
                    if (account==null || account!=client.owner) showAccount()
                    else load("Opening the TorBox file…", { client.selectedFile(entry.kind,entry.id,file.id,account) }) {
                        val prefix = if (entry.kind==CloudKind.TORRENT) "torbox" else "torbox/$account/${entry.kind.wire}"
                        if (account==client.owner) startActivity(playbackIntent(entry.name,file.name,it).putExtra("torbox_playback",true)
                            .resumeFile(this@TorBoxActivity,"$prefix/${entry.id}/${file.id}/${file.bytes}/${file.name}"))
                    }
                }
            }
            if (entry.files.size > start+40) action("More files") { showFiles(entry,start+40) }
            action("Back to library") { showLibrary(entry.key) }
        }
    }

    @Deprecated("The app uses the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        when {
            item != null -> showLibrary(item?.key)
            library!=null && query!=null -> searchDownloads()
            library != null || grant != null || query!=null -> showAccount()
            else -> finish()
        }
    }
}
