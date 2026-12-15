package tv.onibi.app

import android.os.Bundle
import android.os.SystemClock

internal class TorBoxActivity : ServiceScreen() {
    private val client by lazy { TorBoxClient(this) }
    private var grant: DeviceGrant? = null
    private var lastCheck = 0L
    private var library: List<TorBoxItem>? = null
    private var item: TorBoxItem? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showAccount()
    }

    private fun showAccount() {
        grant = null
        library = null
        item = null
        if (client.connected) {
            screen("TorBox", "Account saved on this TV") {
                action("Browse TorBox library") {
                    load("Loading your TorBox library…", client::library) {
                        library = it
                        showLibrary()
                    }
                }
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
        screen("TorBox library", "Playable files in your account", restore) {
            val entries = library.orEmpty()
            if (entries.isEmpty()) note("Your TorBox library has no available videos.")
            for (entry in entries) action(entry.name, "torrent:${entry.id}") { showFiles(entry) }
            action("Back to TorBox") { showAccount() }
        }
    }

    override fun onStop() {
        cancelRequest()
        super.onStop()
    }

    private fun showFiles(entry: TorBoxItem) {
        item = entry
        screen(entry.name, "TorBox") {
            for (file in entry.files) {
                action(file.name, "file:${file.id}") {
                    load("Opening the TorBox file…", { client.fileUrl(entry.id, file.id) }) {
                        startActivity(playbackIntent(entry.name,file.name,it).putExtra("torbox_playback",true))
                    }
                }
            }
            action("Back to library") { showLibrary("torrent:${entry.id}") }
        }
    }

    @Deprecated("The app uses the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        when {
            item != null -> showLibrary("torrent:${item?.id}")
            library != null || grant != null -> showAccount()
            else -> finish()
        }
    }
}
