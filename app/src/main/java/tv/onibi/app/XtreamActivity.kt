package tv.onibi.app

import android.os.Bundle
import java.text.DateFormat
import java.util.Date
import org.json.JSONArray
import org.json.JSONObject

internal class XtreamActivity : ServiceScreen() {
    private val secrets by lazy { OnibiSecrets(this) }
    private val client = XtreamClient()
    private var account: XtreamAccount? = null
    private var groups = emptyList<XtreamGroup>()
    private var group: XtreamGroup? = null
    private var channels = emptyList<XtreamChannel>()
    private var paged = 0
    private var channel: XtreamChannel? = null
    private var configuring = false
    private var favourites = emptyList<XtreamChannel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        account = secrets.read(KEY)?.let { runCatching { XtreamAccount.fromPreference(it) }.getOrNull() }
        favourites = readFavourites()
        if (account == null) signIn() else loadGroups()
    }

    private fun signIn() {
        configuring = true
        screen("Connect Xtream Codes", "Use the server address and credentials supplied by your IPTV provider.") {
            val server = field("Server URL", url = true)
            val username = field("Username")
            val password = field("Password", privateValue = true)
            note("Choose HTTPS if your provider offers it. Entering an HTTP URL sends the login to that provider without transport encryption.")
            action("Connect") {
                val address = server.text.toString()
                val user = username.text.toString()
                val pass = password.text.toString()
                load("Checking your subscription…", {
                    client.connect(XtreamAccount.create(address, user, pass)).also {
                        secrets.write(KEY, it.asPreference())
                    }
                }) {
                    account = it
                    loadGroups()
                }
            }
        }
    }

    private fun loadGroups() {
        val connected = account ?: return signIn()
        configuring = false
        screen("Live TV", "Xtream Codes") {
            action("Load channel groups") { loadGroups() }
            disconnect()
        }
        load("Loading groups…", { client.groups(connected) }) {
            groups = listOf(XtreamGroup(FAVOURITE_GROUP, "Favourites")) + it
            showGroups()
        }
    }

    private fun showGroups(restore: String? = null) {
        group = null
        channel = null
        screen("Live TV", "Xtream channel groups", restore) {
            for (item in groups) {
                action(item.name, groupKey(item)) { loadChannels(item) }
            }
            disconnect()
        }
    }

    private fun loadChannels(selected: XtreamGroup) {
        if (selected.id == FAVOURITE_GROUP) {
            group = selected
            channels = favourites
            paged = 0
            showChannels()
            return
        }
        val connected = account ?: return signIn()
        load("Loading channels…", { client.channels(connected, selected) }) {
            group = selected
            channels = it
            paged = 0
            showChannels()
        }
    }

    private fun showChannels(restore: String? = null) {
        val selected = group ?: return showGroups()
        channel = null
        val start = paged * PAGE_SIZE
        screen(selected.name, "${channels.size} channels", restore) {
            if (channels.isEmpty()) note("Star a channel to keep it in Favourites.")
            for (item in channels.drop(start).take(PAGE_SIZE)) {
                val name = item.number?.let { "$it  ${item.name}" } ?: item.name
                action(name, "channel:${item.id}") { showChannel(item) }
            }
            if (start + PAGE_SIZE < channels.size) action("Next page") {
                paged++
                showChannels()
            }
            if (paged > 0) action("Previous page") {
                paged--
                showChannels()
            }
            action("Channel groups") { showGroups(groupKey(selected)) }
        }
    }

    private fun showChannel(selected: XtreamChannel, programmes: List<XtreamProgramme>? = null) {
        val connected = account ?: return signIn()
        channel = selected
        screen(selected.name, group?.name.orEmpty(), "play") {
            action("Watch live", "play") { play(selected.name, "Live TV", connected.playbackUrl(selected.id), live = true) }
            val starred = favourites.any { it.id == selected.id }
            action(if (starred) "Remove from favourites" else "Add to favourites") {
                val changed = if (starred) favourites.filterNot { it.id == selected.id } else favourites + selected
                load("Saving favourites…", { saveFavourites(changed) }) {
                    favourites = changed
                    if (group?.id == FAVOURITE_GROUP && starred) {
                        channels = favourites
                        paged = minOf(paged, ((channels.size - 1).coerceAtLeast(0) / PAGE_SIZE))
                        showChannels()
                    } else showChannel(selected, programmes)
                }
            }
            if (programmes == null) {
                action("Load programme guide") {
                    load("Loading programmes…", { client.guide(connected, selected) }) {
                        showChannel(selected, it)
                    }
                }
            } else if (programmes.isEmpty()) {
                note("This channel didn’t provide programme listings.")
            } else {
                val time = DateFormat.getTimeInstance(DateFormat.SHORT)
                for (programme in programmes) {
                    note("${time.format(Date(programme.start * 1_000))}  ${programme.title}")
                }
            }
            action("Back to channels") { showChannels("channel:${selected.id}") }
        }
    }

    private fun android.widget.LinearLayout.disconnect() {
        action("Disconnect Xtream") {
            android.app.AlertDialog.Builder(this@XtreamActivity)
                .setMessage("Remove this provider’s saved login from this device?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Disconnect") { _, _ ->
                    load("Disconnecting…", {
                        secrets.write(FAVOURITES, null)
                        secrets.write(KEY, null)
                    }) {
                        account = null
                        favourites = emptyList()
                        signIn()
                    }
                }.show()
        }
    }

    @Deprecated("The app supports older Fire TV versions using the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        when {
            configuring -> finish()
            channel != null -> showChannels("channel:${channel?.id}")
            group != null -> showGroups(group?.let(::groupKey))
            else -> finish()
        }
    }

    private fun groupKey(group: XtreamGroup) = "group:${group.id ?: "all"}"

    private fun readFavourites(): List<XtreamChannel> = runCatching {
        val saved = JSONArray(secrets.read(FAVOURITES) ?: "[]")
        (0 until saved.length()).map { index ->
            val item = saved.getJSONObject(index)
            XtreamChannel(item.getString("id"), item.getString("name"), item.optString("number").ifBlank { null })
        }
    }.getOrDefault(emptyList())

    private fun saveFavourites(channels: List<XtreamChannel>) {
        val saved = JSONArray()
        for (item in channels) {
            saved.put(JSONObject().put("id", item.id).put("name", item.name).put("number", item.number.orEmpty()))
        }
        secrets.write(FAVOURITES, saved.toString())
    }

    companion object {
        const val KEY = "xtream_connection"
        private const val FAVOURITES = "xtream_favourites"
        private const val FAVOURITE_GROUP = "onibi-favourites"
        private const val PAGE_SIZE = 40
    }
}
