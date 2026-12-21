package tv.onibi.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** The guide only knows station IDs. Even private stream paths stay out of its database. */
internal class M3uProfile(val url: String, val xml: String, val revision: String = UUID.randomUUID().toString()) {
    val scope = "m3u_" + opaque(url)
    private fun dir(c: Context) = File(c.noBackupFilesDir,"playlist-$revision")
    fun favourites(c: Context) = c.getSharedPreferences("favourites_$scope",Context.MODE_PRIVATE)
    fun resolve(c: Context,id: String): String? = runCatching {
        if (!id.matches(Regex("m3u_[a-f0-9]{32}"))) return null
        val block = id.substring(4,5)
        val raw = File(dir(c),block).readText()
        val links = OnibiSecrets(c).decode("$revision/$block",raw) ?: return null
        JSONObject(links).getString(id).also { OnibiHttp.parseUrl(it) }
    }.getOrNull()

    fun download(db: GuideStore): Int {
        if (xml.isBlank()) throw XtreamError("Add an XMLTV address under Live playlists first.")
        return db.importGuide(xml,java.time.ZoneId.systemDefault().id)
    }
    private fun remove(c: Context, erase: Boolean) {
        dir(c).deleteRecursively()
        if (erase) {
            favourites(c).edit().clear().apply()
            PlaylistVideos.forget(c,scope)
            GuideStore(c,scope).use { it.clear() }
        }
    }
    fun disconnect(c: Context) = synchronized(lock) {
        if (current(c)?.revision == revision) {
            OnibiSecrets(c).write(KEY,null)
            remove(c,true)
        }
    }

    fun install(c: Context) = synchronized(lock) {
        OnibiHttp.parseUrl(url)
        if (xml.isNotBlank()) OnibiHttp.parseUrl(xml)
        val old = current(c)
        val channels = linkedMapOf<String,XtreamChannel>()
        val blocks = mutableMapOf<String,JSONObject>()
        var budget = 6_000_000
        val attribute = Regex("""(?i)\b(tvg-id|group-title|tvg-name|tvg-chno|tvg-logo)\s*=\s*"([^"]*)"""")
        ProviderData.read(url,false) { stream ->
            val reader = stream.bufferedReader()
            var info = ""
            var group = ""
            val buf = CharArray(8192)
            val line = StringBuilder()
            var tooLong = false
            var count = 0
            fun accept(raw: String) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                if (++count > 220000) throw XtreamError("Use a smaller live TV playlist.")
                val value = raw.trim().removePrefix("\uFEFF")
                if (value.isBlank()) return
                if (value.startsWith("#EXTINF:",true)) {
                    info = value
                    group = ""
                    return
                }
                if (value.startsWith("#EXTGRP:",true)) group = value.substringAfter(':').trim()
                if (value.startsWith("#") || info.isEmpty()) return
                val meta = info
                info = ""
                if (runCatching { OnibiHttp.parseUrl(value) }.isFailure) return
                if (value.length > 4096) return
                var quoted = false
                val split = meta.indexOfFirst { ch ->
                    if (ch == '"') quoted = !quoted
                    ch == ',' && !quoted
                }
                if (split < 0) return
                val fields = attribute.findAll(meta.substring(0,split)).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }
                fun clean(t: String) = t.take(130).trim().takeUnless { it.contains("://") }.orEmpty()
                val name = clean(meta.substring(split+1))
                    .ifBlank { clean(fields["tvg-name"].orEmpty()) }
                if (name.isBlank()) return
                val guide = clean(fields["tvg-id"].orEmpty())
                val category = clean(fields["group-title"].orEmpty().ifBlank { group }).ifBlank { "Other" }
                val number = fields["tvg-chno"]?.take(10)?.takeIf { it.all(Char::isDigit) }
                val key = listOf(category,name,guide,number).joinToString("\u0000")
                var id = "m3u_" + opaque(key).take(32)
                if (id in channels) id = "m3u_" + opaque("$key|$value").take(32)
                budget -= value.length + key.length
                if (budget < 0 || channels.size >= 20000) throw XtreamError("Use a live playlist with fewer channels or shorter addresses.")
                channels[id] = XtreamChannel(id,name,number,guide,groupId=category,logo=StationLogos.address(url,fields["tvg-logo"]))
                blocks.getOrPut(id.substring(4,5)) { JSONObject() }.put(id,value)
            }
            while (true) {
                val read = reader.read(buf)
                if (read == -1) break
                for (i in 0 until read) {
                    val ch = buf[i]
                    if (ch == '\n' || ch == '\r') {
                        if (tooLong) info = "" else if (line.isNotEmpty()) accept(line.toString())
                        line.clear()
                        tooLong = false
                    } else if (line.length < 8192) line.append(ch) else tooLong = true
                }
            }
            if (!tooLong && line.isNotEmpty()) accept(line.toString())
        }
        if (channels.isEmpty()) throw XtreamError("No named HTTP or HTTPS channels found. Check the M3U address.")
        val secrets = OnibiSecrets(c)
        val folder = dir(c)
        check(folder.mkdirs())
        try {
            for ((key,links) in blocks) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                File(folder,key).writeText(secrets.encode("$revision/$key",links.toString()))
            }
            val data = JSONObject().put("url",url).put("xml",xml).put("revision",revision).toString()
            GuideStore(c,scope).use { db ->
                db.transaction { database ->
                    if (old?.scope==scope && old.xml!=xml) {
                        database.delete("feeds","owner=?",arrayOf(scope))
                        database.delete("programmes","owner=?",arrayOf(scope))
                        database.delete("freshness","owner=? AND id=?",arrayOf(scope,"xml"))
                    }
                    db.saveChannels(channels.values.toList(),null)
                    secrets.write(KEY,data)
                }
            }
        } catch (failure: Exception) {
            if (current(c)?.revision != revision) folder.deleteRecursively()
            throw failure
        }
        if (old != null) runCatching { old.remove(c,old.scope != scope) }
        channels.size
    }
    companion object {
        private val lock = Any()
        private const val KEY = "m3u_live"
        fun current(c: Context): M3uProfile? = runCatching {
            val data = JSONObject(OnibiSecrets(c).read(KEY) ?: return null)
            M3uProfile(data.getString("url"),data.getString("xml"),UUID.fromString(data.getString("revision")).toString())
        }.getOrNull()
    }
}

internal class LiveFeed private constructor(val account: XtreamAccount?,private val playlist: M3uProfile?) {
    val scope = playlist?.scope ?: requireNotNull(account).scope
    val hasGuide get() = account!=null || !playlist?.xml.isNullOrBlank()
    val imageOrigin get() = playlist?.url ?: requireNotNull(account).base
    fun channels(db: GuideStore,g: XtreamGroup) = if (account == null) db.channels(g.id) else db.loadChannels(account,g)
    fun download(db: GuideStore) = playlist?.download(db) ?: db.importGuide(requireNotNull(account))
    fun url(c: Context,id: String) = if (playlist != null) playlist.resolve(c,id)
        else if (id.matches(Regex("[0-9]+"))) account?.playbackUrl(id) else null
    companion object {
        fun open(c: Context,intent: Intent) = if (intent.getBooleanExtra("playlist",false))
            M3uProfile.current(c)?.let { LiveFeed(null,it) }
        else c.xtream()?.let { LiveFeed(it,null) }
    }
}

internal class LivePlaylistActivity : ServiceScreen() {
    private var profile: M3uProfile? = null
    private var stations = emptyList<XtreamChannel>()
    private var page = "home"
    private var group = ""
    private var offset = 0
    private var from = "home"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        home()
    }
    private fun home() {
        page = "home"
        profile = M3uProfile.current(this)
        val p = profile
        screen("Live TV","Choose a connection or open a saved playlist.") {
            if (p!=null || xtream()!=null) action("Search channels and programmes") { startActivity(liveSearch()) }
            action(if (xtream() == null) "Connect Xtream" else "Xtream channels and guide") {
                startActivity(Intent(this@LivePlaylistActivity,XtreamActivity::class.java))
            }
            if (p == null) action("Add an M3U playlist") { setup() }
            else {
                note("Saved M3U playlist")
                action("Channel guide") { guide() }
                action("All channels") { browse("all") }
                action("Favourites") { browse("favourites") }
                action("Groups") { groups() }
                action("Search this playlist and guide") { startActivity(liveSearch("M3U")) }
                if (p.xml.isNotEmpty()) {
                    action("Update XMLTV guide") {
                        load("Downloading listings…",{ GuideStore(applicationContext,p.scope).use { p.download(it) } }) {
                            message("Saved $it listings.")
                        }
                    }
                    action("Sports and teams") {
                        val sports = Sport.values()
                        AlertDialog.Builder(this@LivePlaylistActivity).setTitle("Events").setOnKeyListener(RemoteGuard())
                            .setItems(sports.map { it.label }.toTypedArray()) { _,i ->
                                startActivity(Intent(this@LivePlaylistActivity,SportsBoard::class.java)
                                    .putExtra("playlist",true).putExtra("sport",sports[i].name))
                            }.show()
                    }
                } else note("Add an XMLTV address to see programme times and sports.")
                action("Refresh playlist") { install(p.url,p.xml) }
                action("Edit playlist and guide") { setup() }
                action("Remove playlist") {
                    AlertDialog.Builder(this@LivePlaylistActivity).setTitle("Remove this playlist, guide and favourites?")
                        .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null).setPositiveButton("Remove") { _,_ ->
                            load("Removing…",{ p.disconnect(applicationContext) }) { stations = emptyList(); home() }
                        }.show()
                }
            }
            action("Back") { finish() }
        }
        if (p != null) load("Reading saved channels…", { GuideStore(applicationContext,p.scope).use { it.channels() } }) {
            stations = it
            message("${it.size} channels in the M3U playlist")
        }
    }
    private fun setup() {
        page = "edit"
        screen("M3U playlist","Use a direct address. Prefer HTTPS. HTTP sends addresses and credentials in clear text. A new playlist replaces the saved one after import.") {
            val url = field("M3U address",profile?.url.orEmpty(),true).apply { isSaveEnabled = false }
            val xml = field("XMLTV guide address (optional)",profile?.xml.orEmpty(),true).apply { isSaveEnabled = false }
            action("Import channels") { install(url.text.toString().trim(),xml.text.toString().trim()) }
            action("Cancel") { home() }
        }
    }
    private fun install(url: String,xml: String) {
        load("Importing channel list…",{ M3uProfile(url,xml).install(applicationContext) }) { home() }
    }
    private fun groups(start: Int = 0) {
        page = "groups"
        val names = stations.map { it.groupId }.distinct().sortedBy { it.lowercase() }
        screen("Channel groups") {
            if (start>0) action("Previous groups") { groups(start-40) }
            for (name in names.drop(start).take(40)) action(name) { group = name; browse("group") }
            if (names.size > start+40) action("More groups") { groups(start+40) }
            action("Live TV") { home() }
        }
    }
    private fun guide(group: String? = null,channel: String? = null,favourites: Boolean=false) {
        startActivity(Intent(this,TimelineActivity::class.java).putExtra("playlist",true)
            .putExtra("group",group).putExtra("channel",channel).putExtra("starred",favourites)
            .putExtra("group_name",if (favourites) "Favourites" else group ?: "All channels"))
    }
    private fun browse(mode: String,start: Int = 0) {
        from = if (mode == "group") "groups" else "home"
        page = "channels"
        val p=profile ?: return
        val prefs = p.favourites(this)
        val rows = when (mode) {
            "group" -> stations.filter { it.groupId == group }
            "favourites" -> stations.filter { prefs.contains(it.id) }
            else -> stations
        }
        offset = if (start >= rows.size) (start-40).coerceAtLeast(0) else start
        screen(if (mode=="group") group else "Channels","${rows.size} channels   ·   Select for playback, favourites and listings.") {
            if (rows.isNotEmpty()) {
                val category=group.takeIf { mode=="group" }
                val starred=mode=="favourites"
                val label=if (starred) "Favourites" else category ?: "All channels"
                action("TV guide  ·  $label") { guide(category,favourites=starred) }
                action("Search this list and its programmes") {
                    startActivity(liveSearch("M3U",category,label).putExtra("starred",starred))
                }
                logoSwitch(p.scope) { browse(mode,offset) }
            }
            if (offset > 0) action("Previous channels") { browse(mode,offset-40) }
            for (c in rows.drop(offset).take(40)) {
                val fav = prefs.contains(c.id)
                stationRow(p.scope,p.url,c,fav) {
                    val choices = arrayOf("Play live","Open in guide",if (fav) "Remove favourite" else "Add favourite")
                    AlertDialog.Builder(this@LivePlaylistActivity).setTitle(c.name).setOnKeyListener(RemoteGuard())
                        .setItems(choices) { _,i -> when(i) {
                            0 -> startActivity(liveIntent(rows,c))
                            1 -> guide(if (mode=="group") group else null,c.id,mode=="favourites")
                            else -> {
                                if (fav) prefs.edit().remove(c.id).apply() else prefs.edit().putBoolean(c.id,true).apply()
                                browse(mode,offset)
                            }
                        } }.show()
                }
            }
            if (offset+40 < rows.size) action("More channels") { browse(mode,offset+40) }
            if (rows.isEmpty()) note("No channels here yet.")
            action("Live TV") { home() }
        }
    }
    @Deprecated("Fire TV Back")
    override fun onBackPressed() {
        if (cancelRequest()) {
            if (page=="home") finish() else home()
            return
        }
        when {
            page=="home" -> finish()
            page=="channels" && from=="groups" -> groups()
            else -> home()
        }
    }
}
