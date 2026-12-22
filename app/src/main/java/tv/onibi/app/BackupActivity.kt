package tv.onibi.app

import android.os.Bundle

internal object AlternateFeeds {
    private val quality = Regex("""\b(4k|uhd|fhd|hd|sd|1080p|720p|2160p|hevc)\b""")
    private fun name(value: String) = searchText(value.replace("+"," plus ")).replace(quality,"")
        .replace(Regex(" +")," ").trim()
    fun choices(primary: XtreamChannel,stations: List<XtreamChannel>): List<XtreamChannel> {
        val expected = name(primary.name)
        if (expected.isBlank()) return emptyList()
        return stations.asSequence().filter { c ->
            val guideMatch = primary.guideId.isNotBlank() && primary.guideId==c.guideId
            val conflict = primary.guideId.isNotBlank() && c.guideId.isNotBlank() && !guideMatch
            !conflict && expected==name(c.name)
        }.sortedByDescending { primary.guideId.isNotEmpty() && it.guideId==primary.guideId }
            .distinctBy { it.id }.take(20).toList()
    }
}

internal class BackupActivity : ServiceScreen() {
    private val secrets by lazy { OnibiSecrets(this) }
    private lateinit var primary: XtreamAccount
    private val key get() = "xtream_alt_${primary.scope}"
    private val source by lazy {
        val id = intent.getStringExtra("channel") ?: return@lazy null
        XtreamChannel(id,intent.getStringExtra("label").orEmpty(),null,intent.getStringExtra("guide").orEmpty())
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        primary = xtream() ?: return finish()
        display()
    }
    private fun display() {
        val alternate = secrets.read(key)?.let { runCatching { XtreamAccount.fromPreference(it) }.getOrNull() }
        val channel = source
        if (alternate==null) {
            screen("Backup live TV server","Enter this server’s own login. Use HTTPS where available. An HTTP server receives the login without encryption.") {
                val server = field("Server URL",url=true)
                val user = field("Username")
                val password = field("Password",privateValue=true)
                action("Connect this backup") {
                    val address = server.text.toString()
                    val name = user.text.toString()
                    val pass = password.text.toString()
                    load("Checking the backup login…",{
                        val account = XtreamAccount.create(address,name,pass)
                        if (account.scope==primary.scope) throw XtreamError("This is already your primary connection.")
                        val saved = XtreamClient().connect(account)
                        if (!Thread.currentThread().isInterrupted) secrets.write(key,saved.asPreference())
                    }) { display() }
                }
                action("Cancel") { finish() }
            }
            return
        }
        screen("Backup live TV server","${java.net.URI(alternate.base).host}  ·  Only used when you ask for a backup feed.") {
            if (channel!=null) {
                action("Find alternatives for ${channel.name}") {
                    load("Reading backup channels…",{
                        GuideStore(applicationContext,alternate.scope).use {
                            AlternateFeeds.choices(channel,it.loadChannels(alternate,XtreamGroup(null,"All channels")))
                        }
                    }) { matches ->
                        if (matches.isEmpty()) message("No close match for this channel and region.")
                        else screen(channel.name,"Choose an alternate feed. Your favourites and guide stay on the main server.") {
                            for (c in matches) action(c.name,"alt/${c.id}") {
                                startActivity(playbackIntent(c.name,"Backup live feed",alternate.playbackUrl(c.id),live=true)
                                    .putExtra("backup_scope",alternate.scope))
                            }
                            action("Back") { display() }
                        }
                    }
                }
            } else note("Choose a channel under Live TV, then select Backup feed.")
            action("Disconnect backup") {
                load("Removing this backup…",{ remove(applicationContext,primary) }) { finish() }
            }
            action("Done") { finish() }
        }
    }

    override fun onStop() {
        cancelRequest()
        super.onStop()
    }

    companion object {
        fun remove(context: android.content.Context,primary: XtreamAccount) {
            val secrets = OnibiSecrets(context)
            val k = "xtream_alt_${primary.scope}"
            val alternate = secrets.read(k)?.let { runCatching { XtreamAccount.fromPreference(it) }.getOrNull() }
            if (alternate!=null && alternate.scope!=primary.scope)
                GuideStore(context,alternate.scope).use { it.clear() }
            secrets.write(k,null)
        }
    }
}
