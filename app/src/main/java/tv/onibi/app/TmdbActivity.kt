package tv.onibi.app

import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo

internal class TmdbActivity : ServiceScreen() {
    private val client by lazy { TmdbClient(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showConnection()
    }

    private fun showConnection() {
        if (client.connected) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            val usingBackend = client.usingBackend
            val description = if (usingBackend) "Metadata uses the configured backend."
                else "A read token is saved on this device."
            screen("TMDB", description) {
                action("Verify read access") {
                    load("Checking TMDB…", client::verify) { message("TMDB read access verified.") }
                }
                if (usingBackend) {
                    action("Use a token on this device") { showTokenEntry() }
                } else {
                    action("Clear TMDB token") {
                        load("Clearing the token…", client::disconnect) { showConnection() }
                    }
                }
                action("Back") { finish() }
            }
            return
        }
        showTokenEntry()
    }

    private fun showTokenEntry() {
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        screen("Connect TMDB", "Find your API Read Access Token under Settings → API at themoviedb.org.") {
            val token = field("API Read Access Token", privateValue = true).apply {
                isSaveEnabled = false
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            }
            action("Verify and save") {
                val candidate = token.text.toString()
                load("Checking TMDB…", { client.connect(candidate) }) {
                    token.text.clear()
                    showConnection()
                    message("TMDB read access verified.")
                }
            }
            action("Back") { if (client.connected) showConnection() else finish() }
        }
    }
}
