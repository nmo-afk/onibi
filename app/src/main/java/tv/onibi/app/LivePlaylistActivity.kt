package tv.onibi.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** The guide only knows station IDs. Even private stream paths stay out of its database. */
internal class M3uProfile(val url: String, xml: String, val revision: String = UUID.randomUUID().toString()) {
    var xml=xml
        private set
    val scope = "m3u_" + opaque(url)
    private fun dir(c: Context) = File(c.noBackupFilesDir,"playlist-$revision")
    fun favourites(c: Context) = c.getSharedPreferences("favourites_$scope",Context.MODE_PRIVATE)
    fun resolve(c: Context,id: String): String? = runCatching {
        if (!id.matches(Regex("m3u_[a-f0-9]{32}"))) return null
        // Older installations used the first hash digit instead of bounded pages.
        val block = GuideStore(c,scope).use { store ->
            store.readableDatabase.rawQuery("SELECT part FROM stations WHERE owner=? AND id=?",arrayOf(scope,id)).use {
                if (!it.moveToFirst()) return null
                it.getString(0)?.takeIf { key -> key.matches(Regex("p[0-9]+")) } ?: id.substring(4,5)
            }
        }
        val raw = File(dir(c),block).readText()
        val links = OnibiSecrets(c).decode("$revision/$block",raw) ?: return null
        JSONObject(links).getString(id).takeIf { LiveSelection.liveItem("","",it) }
    }.getOrNull()

    fun download(db: GuideStore,active: ()->Boolean={true}): Int {
        if (xml.isBlank()) throw XtreamError("Add an XMLTV address under Live playlists first.")
        return db.importGuide(xml,java.time.ZoneId.systemDefault().id,{ active() && current(db.app)?.revision==revision })
    }
    private fun remove(c: Context, erase: Boolean) {
        dir(c).deleteRecursively()
        if (erase) {
            favourites(c).edit().clear().apply()
            GuideStore(c,scope).use { it.clear() }
        }
    }
    fun disconnect(c: Context) = synchronized(lock) {
        if (current(c)?.revision == revision) {
            OnibiSecrets(c).write(KEY,null)
            remove(c,true)
        }
    }

    fun install(c: Context, expected: String?=null,active: ()->Boolean={true}) = synchronized(lock) {
        OnibiHttp.parseUrl(url)
        if (xml.isNotBlank()) OnibiHttp.parseUrl(xml)
        val old = current(c)
        if (expected!=null && old?.revision!=expected) throw InterruptedException()
        val selection=LiveSelection.current(c,scope)
        val groups=linkedSetOf<String>()
        val favourites=LiveFavourites.ids(c,scope)
        val secrets = OnibiSecrets(c)
        val folder = dir(c)
        check(folder.mkdirs())
        val size=try {
            GuideStore(c,scope).use { db ->
                db.replaceChannels(valid={ active() && LiveSelection.current(c,scope)==selection && current(c)?.revision==old?.revision },
                    writeLinks={ key,links -> File(folder,key).writeText(secrets.encode("$revision/$key",links)) },
                    publish={ database ->
                        if (old?.scope==scope && old.xml!=xml) db.clearXml(database)
                        db.saveGroups(database,groups.map { XtreamGroup(it,it) })
                        db.mark(database,"selection",selection.code)
                        secrets.write(KEY,JSONObject().put("url",url).put("xml",xml).put("revision",revision).toString())
                    }) { batch ->
                    ProviderData.read(url,xml=false,live=true) { stream ->
                        parse(stream,selection,batch,groups,favourites)
                    }
                }
            }
        } catch (failure: Exception) {
            if (current(c)?.revision==revision) {
                val previous=old?.let { JSONObject().put("url",it.url).put("xml",it.xml).put("revision",it.revision).toString() }
                secrets.write(KEY,previous)
            }
            folder.deleteRecursively()
            throw failure
        }
        if (old != null) runCatching { old.remove(c,old.scope != scope) }
        size
    }

    fun parse(stream: java.io.InputStream,selection: LiveSelection,batch: ChannelBatch,
              groups: MutableSet<String> = linkedSetOf(),favourites: Set<String> = emptySet()) {
        val attribute = Regex("""(?i)\b(tvg-id|group-title|tvg-name|tvg-chno|tvg-logo|tvg-country|tvg-language|url-tvg|x-tvg-url)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s,]+))""")
        fun attributes(line: String)=attribute.findAll(line).associate { match ->
            match.groupValues[1].lowercase() to match.groupValues.drop(2).firstOrNull { it.isNotEmpty() }.orEmpty().trim()
        }
        val reader = stream.bufferedReader()
        var info = ""
        var group = ""
        val buf = CharArray(8192)
        val line = StringBuilder()
        var tooLong = false
        fun accept(raw: String) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val value = raw.trim().removePrefix("\uFEFF")
            if (value.isBlank()) return
            if (value.startsWith("#EXTM3U",true) && xml.isBlank()) {
                val header=attributes(value)
                val advertised=header["url-tvg"] ?: header["x-tvg-url"]
                if (!advertised.isNullOrBlank()) runCatching {
                    ProviderData.guideRedirect(url,advertised.substringBefore(',').trim())?.let { xml=it }
                }
                return
            }
            if (value.startsWith("#EXTINF:",true)) {
                info = value
                group = ""
                return
            }
            if (value.startsWith("#EXTGRP:",true)) group = value.substringAfter(':').trim()
            if (value.startsWith("#") || info.isEmpty()) return
            val meta = info
            info = ""
            if (value.length > 4096) return
            var quote: Char?=null
            var split=-1
            for ((i,ch) in meta.withIndex()) {
                if (quote!=null) {
                    if (ch==quote) quote=null
                } else if (ch=='"' || ch=='\'' && meta.substring(0,i).trimEnd().endsWith('=')) quote=ch
                else if (ch==',') { split=i; break }
            }
            if (split < 0) return
            val fields=attributes(meta.substring(0,split))
            fun clean(t: String) = t.take(130).trim().takeUnless { it.contains("://") }.orEmpty()
            val name = clean(meta.substring(split+1))
                .ifBlank { clean(fields["tvg-name"].orEmpty()) }
            if (name.isBlank()) return
            val rawGuide=clean(fields["tvg-id"].orEmpty())
            val guide = rawGuide.takeUnless { it.lowercase() in setOf("0","null","none","n/a","-") }.orEmpty()
            val category = clean(fields["group-title"].orEmpty().ifBlank { group }).ifBlank { "Other" }
            if (!LiveSelection.liveItem(category,meta,value)) return
            groups.add(category)
            val enabled=selection.accepts(category,name,fields["tvg-country"].orEmpty(),fields["tvg-language"].orEmpty(),guide)
            if (!enabled && favourites.isEmpty()) return
            val number = fields["tvg-chno"]?.take(10)?.takeIf { it.all(Char::isDigit) }
            val key = listOf(category,name,rawGuide,number).joinToString("\u0000")
            val id = "m3u_" + opaque(key).take(32)
            val alternate="m3u_" + opaque("$key|$value").take(32)
            if (!enabled && id !in favourites && alternate !in favourites) return
            val savedId=if (!enabled && id !in favourites) alternate else id
            batch.add(XtreamChannel(savedId,name,number,guide,groupId=category,logo=StationLogos.candidate(url,fields["tvg-logo"])),
                value,alternate,enabled)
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
        if (tooLong || info.isNotEmpty()) throw XtreamError("Incomplete playlist. Previous channels kept.")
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
    private var modeShown = "all"
    private var shownFavourites=emptySet<String>()

    override fun onRestart() {
        super.onRestart()
        val p=profile ?: return
        if (page=="channels" && shownFavourites!=LiveFavourites.ids(this,p.scope)) browse(modeShown,offset)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        home()
    }
    private val refreshed: (String)->Unit = { owner ->
        if (owner==profile?.scope && !isFinishing) {
            if (page=="home") home()
            else if (page=="channels" || page=="groups") {
                profile=M3uProfile.current(this)
                load("Reading saved channels…", { GuideStore(applicationContext,owner).use { it.channels() } }) {
                    stations=it
                    if (page=="channels") browse(modeShown,offset)
                }
            }
        }
    }
    override fun onStart() {
        super.onStart()
        LiveRefresh.observe(refreshed)
        LiveRefresh.check(this)
    }
    override fun onStop() {
        LiveRefresh.remove(refreshed)
        super.onStop()
    }

    private fun home() {
        page = "home"
        profile = M3uProfile.current(this)
        val p = profile
        screen("Live TV","Choose a connection or open a saved playlist.",pinned=if (p!=null || xtream()!=null) 2 else 0) {
            if (p!=null || xtream()!=null) action("Search channels and programmes") { startActivity(liveSearch()) }
            action(if (xtream() == null) "Connect Xtream" else "Xtream channels and guide") {
                startActivity(Intent(this@LivePlaylistActivity,XtreamActivity::class.java))
            }
            action(LiveRefresh.label(this@LivePlaylistActivity),"live_selection") {
                LiveRefresh.options(this@LivePlaylistActivity) { home() }
            }
            if (p == null) action("Add an M3U playlist") { setup() }
            else {
                note(LiveRefresh.status(this@LivePlaylistActivity,p.scope))
                action("Channel guide") { guide() }
                action("All channels") { browse("all") }
                liveCategory("Favourites","favourites",{ guide(favourites=true) }) { browse("favourites") }
                action("Groups") { groups() }
                categoryManager(p.scope)
                action("Search this playlist and guide") { startActivity(liveSearch("M3U")) }
                if (p.xml.isNotEmpty()) {
                    action("Update XMLTV guide") {
                        load("Downloading listings…",{ GuideStore(applicationContext,p.scope).use { p.download(it) } }) {
                            refreshed(p.scope)
                            message("Saved $it listings.")
                        }
                    }
                } else note("Add an XMLTV address to see programme times.")
                action("Refresh playlist") { install(p.url,p.xml) }
                action("Edit playlist and guide") { setup() }
                action("Remove playlist") {
                    AlertDialog.Builder(this@LivePlaylistActivity).setTitle("Remove this playlist, guide and favourites?")
                        .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null).setPositiveButton("Remove") { _,_ ->
                            load("Removing…",{ p.disconnect(applicationContext) }) { stations = emptyList(); LiveRefresh.check(this@LivePlaylistActivity,true); home() }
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
        load("Importing channel list…",{ M3uProfile(url,xml).install(applicationContext) }) {
            LiveRefresh.check(this,true)
            home()
        }
    }
    private fun groups(start: Int = 0) {
        page = "groups"
        val names = stations.map { it.groupId }.distinct()
        screen("Channel groups","Select a group for the guide   ·   Menu for the channel list   ·   Left for controls",pinned=2) {
            action("Search channels and programmes") { startActivity(liveSearch("M3U")) }
            action("Channel guide") { guide() }
            if (start==0) liveCategory("Favourites","favourites",{ guide(favourites=true) }) { browse("favourites") }
            if (start>0) action("Previous groups") { groups(start-40) }
            for (name in names.drop(start).take(40)) liveCategory(name,"group/$name",{ guide(name) }) {
                group=name
                browse("group")
            }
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
        modeShown=mode
        shownFavourites=LiveFavourites.ids(this,p.scope)
        if (mode=="favourites") {
            load("Reading favourites…",{
                GuideStore(applicationContext,p.scope).use { LiveDirectory.sorted(it.favouriteChannels()) }
            }) { showChannels(mode,start,p,it) }
            return
        }
        showChannels(mode,start,p,if (mode=="group") stations.filter { it.groupId==group } else stations)
    }
    private fun showChannels(mode: String,start: Int,p: M3uProfile,rows: List<XtreamChannel>) {
        offset = if (start >= rows.size) (start-40).coerceAtLeast(0) else start
        screen(when (mode) { "group" -> group; "favourites" -> "Favourites"; else -> "Channels" },"${rows.size} channels   ·   Select for playback, favourites and listings   ·   Left for controls",pinned=if (rows.isEmpty()) 0 else 2) {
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
                val fav = c.id in shownFavourites
                stationRow(p.scope,p.url,c,fav) {
                    val choices = arrayOf("Play live","Open in guide",LiveFavourites.label(fav))
                    AlertDialog.Builder(this@LivePlaylistActivity).setTitle(c.name).setOnKeyListener(RemoteGuard())
                        .setItems(choices) { _,i -> when(i) {
                            0 -> startActivity(liveIntent(rows,c))
                            1 -> guide(if (mode=="group") group else null,c.id,mode=="favourites")
                            else -> {
                                LiveFavourites.set(this@LivePlaylistActivity,p.scope,c,!fav)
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
