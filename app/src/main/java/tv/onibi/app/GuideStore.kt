package tv.onibi.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class Airing(val programme: XtreamProgramme, val channels: List<XtreamChannel>) {
    val feedLabel get() = if (channels.size == 1) "1 feed" else "${channels.size} feeds"
}

internal object GuideWindow {
    private val quality = Regex("""\b(uhd|sd|hd|fhd|4k|1080p|720p|live|en vivo)\b""")
    private val versus = Regex("""\b(vs?|versus|contra|gegen)\b""")
    fun key(title: String) = searchText(title).replace(quality, "").replace(versus, "v")
        .replace(Regex(" +"), " ").trim().ifBlank { searchText(title) }

    fun group(entries: Sequence<Pair<XtreamChannel,XtreamProgramme>>): List<Airing> {
        val buckets = linkedMapOf<Pair<String,Long>, Pair<XtreamProgramme,LinkedHashMap<String,XtreamChannel>>>()
        for ((c,p) in entries) {
            val row = buckets.getOrPut(key(p.title) to p.start) { p to linkedMapOf() }
            row.second[c.id] = c
        }
        return buckets.values.map { Airing(it.first, it.second.values.toList()) }.sortedBy { it.programme.start }
    }
}

internal class GuideRules(context: Context, scope: String) {
    private val prefs = context.getSharedPreferences("guide_$scope", Context.MODE_PRIVATE)
    fun source(c: XtreamChannel) = prefs.getString("source.${c.id}", null) ?: c.guideId
    fun offset(c: XtreamChannel) = prefs.getInt("minutes.${c.id}", 0) * 60L
    fun setSource(c: XtreamChannel, id: String) = prefs.edit().putString("source.${c.id}",id).apply()
    fun shift(c: XtreamChannel, minutes: Int) = prefs.edit()
        .putInt("minutes.${c.id}", (offset(c).toInt()/60 + minutes).coerceIn(-720,720)).apply()
    fun reset(c: XtreamChannel) = prefs.edit().remove("minutes.${c.id}").remove("source.${c.id}").apply()
    fun clear() = prefs.edit().clear().apply()
}

internal enum class ListingRange(val label: String) {
    DAY("Next 24 hours"), LIVE("On now"), THREE_DAYS("Next three days"), REPLAY("Available replays"), CHANNELS("Channels only")
}

internal class GuideStore(context: Context, val scope: String = "device") :
    SQLiteOpenHelper(context.applicationContext, "guide.db", null, 5) {
    init { setWriteAheadLoggingEnabled(true) }
    val app=context.applicationContext
    val rules = GuideRules(context, scope)
    private fun createMappings(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE guide_map(owner TEXT,station TEXT,source TEXT,PRIMARY KEY(owner,station))")
    }
    override fun onCreate(db: SQLiteDatabase) {
        createMappings(db)
        db.execSQL("CREATE TABLE programmes(owner TEXT, feed TEXT, start INTEGER, end_time INTEGER, title TEXT, PRIMARY KEY(owner,feed,start))")
        db.execSQL("CREATE INDEX by_time ON programmes(owner,end_time)")
        db.execSQL("CREATE TABLE feeds(owner TEXT,id TEXT,name TEXT,logo TEXT,PRIMARY KEY(owner,id))")
        db.execSQL("CREATE TABLE freshness(owner TEXT,id TEXT,at_time INTEGER, PRIMARY KEY(owner,id))")
        db.execSQL("CREATE TABLE stations(owner TEXT,id TEXT,name TEXT,num TEXT,guide TEXT,archive INTEGER,category TEXT,logo TEXT,part TEXT,enabled INTEGER NOT NULL DEFAULT 1, PRIMARY KEY(owner,id))")
        createGuideIndices(db)
    }
    private fun createGuideIndices(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX station_group ON stations(owner,category)")
        db.execSQL("CREATE TABLE channel_groups(owner TEXT,id TEXT,name TEXT,PRIMARY KEY(owner,id))")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.execSQL("DROP TABLE IF EXISTS listings")
            onCreate(db)
        } else {
            if (old<5) {
                createMappings(db)
                // Fetch the expanded icon fields and rebuild matches once, keeping the old data readable.
                db.execSQL("DELETE FROM freshness WHERE id IN ('selection','xml_selection')")
            }
            if (old<3) db.execSQL("ALTER TABLE stations ADD COLUMN logo TEXT")
            if (old<4) {
                db.execSQL("DROP TABLE IF EXISTS catalog")
                db.execSQL("DELETE FROM freshness WHERE id LIKE 'catalog:%'")
                db.execSQL("ALTER TABLE stations ADD COLUMN part TEXT")
                db.execSQL("ALTER TABLE stations ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE feeds ADD COLUMN logo TEXT")
                createGuideIndices(db)
            }
        }
    }

    fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransactionNonExclusive()
        try {
            val result = block(db)
            db.setTransactionSuccessful()
            return result
        } finally {
            db.endTransaction()
        }
    }

    fun clear() {
        transaction { db ->
            for (table in listOf("programmes","feeds","guide_map","freshness","stations","channel_groups"))
                db.delete(table,"owner IN (?,?,?,?)",arrayOf(scope,otherGuide,pendingStations,"$scope:extra"))
        }
        rules.clear()
        StationLogos.clear(app,scope)
    }

    fun stamp(id: String): Long = readableDatabase.rawQuery(
        "SELECT at_time FROM freshness WHERE owner=? AND id=?", arrayOf(scope,id)).use {
        if (it.moveToFirst()) it.getLong(0) else 0L
    }
    fun mark(db: SQLiteDatabase, id: String, now: Long = epochNow()) {
        db.execSQL("INSERT OR REPLACE INTO freshness VALUES(?,?,?)",arrayOf<Any>(scope,id,now))
    }

    val otherGuide get() = "$scope:xml"
    val pendingStations get() = "$scope:pending"
    fun guideOwner() = if (stamp("xml_slot")==1L) otherGuide else scope

    fun clearXml(db: SQLiteDatabase) {
        for (owner in listOf(scope,otherGuide)) {
            db.delete("guide_map","owner=?",arrayOf(owner))
            db.delete("feeds","owner=?",arrayOf(owner))
            db.delete("programmes","owner=? AND feed LIKE 'x%'",arrayOf(owner))
        }
        db.delete("freshness","owner=? AND id IN ('xml','xml_slot','xml_rows')",arrayOf(scope))
    }

    fun saveGroups(groups: List<XtreamGroup>) = transaction { saveGroups(it,groups) }

    fun saveGroups(db: SQLiteDatabase,groups: List<XtreamGroup>) {
        if (groups.none { it.id!=null }) return
        db.delete("channel_groups","owner=?",arrayOf(scope))
        for (g in groups) if (g.id!=null) db.execSQL("INSERT OR REPLACE INTO channel_groups VALUES(?,?,?)",
            arrayOf(scope,g.id,g.name.take(180)))
        mark(db,"groups")
    }

    fun savedGroups(enabledOnly: Boolean=false): List<XtreamGroup> = buildList {
        val filter=if (enabledOnly) " AND EXISTS (SELECT 1 FROM stations s WHERE s.owner=g.owner AND s.category=g.id AND s.enabled=1)" else ""
        readableDatabase.rawQuery("SELECT g.id,g.name FROM channel_groups g WHERE g.owner=?$filter ORDER BY g.rowid",arrayOf(scope)).use { c ->
            while (c.moveToNext()) add(XtreamGroup(c.getString(0),c.getString(1)))
        }
        // Playlists installed before the separate category index used the category name as ID.
        if (isEmpty() && scope.startsWith("m3u_") && !enabledOnly) {
            readableDatabase.rawQuery("SELECT DISTINCT category FROM stations WHERE owner=?",arrayOf(scope)).use { c ->
                while (c.moveToNext()) add(XtreamGroup(c.getString(0),c.getString(0)))
            }
        }
        if (isNotEmpty() || stamp("channels:")>0) add(0,XtreamGroup(null,"All channels"))
    }

    fun channelCount(group: String?=null): Int {
        val filter=if (group==null) "" else " AND category=?"
        return android.database.DatabaseUtils.longForQuery(readableDatabase,
            "SELECT count(*) FROM stations WHERE owner=? AND enabled=1$filter",listOfNotNull(scope,group).toTypedArray()).toInt()
    }

    fun favouriteChannels(group: String?=null): List<XtreamChannel> {
        if (!scope.startsWith("m3u_")) {
            val saved=LiveFavourites.read(app).filter { group==null || it.groupId==group }
            if (saved.isEmpty()) return emptyList()
            val current=starred(group,saved.mapTo(hashSetOf()) { it.id }).associateBy { it.id }
            return saved.map { current[it.id] ?: it }
        }
        val ids=LiveFavourites.ids(app,scope)
        return starred(group,ids)
    }

    private fun starred(group: String?, ids: Set<String>): List<XtreamChannel> {
        if (ids.isEmpty()) return emptyList()
        // Preserve playlist order. Bind only saved IDs on ordinary lists. For very large
        // sets stay under Fire OS SQLite's argument limit and filter before creating objects.
        return selectChannels(group,0,-1,true,ids)
    }

    fun channels(group: String? = null, offset: Int=0, limit: Int=-1,includeHidden: Boolean=false) =
        selectChannels(group,offset,limit,includeHidden,null)

    fun eachEnabledChannel(visit:(XtreamChannel)->Unit) {
        selectChannels(null,0,-1,false,null,visit)
    }

    private fun selectChannels(group: String?,offset: Int,limit: Int,includeHidden: Boolean,ids: Set<String>?,
                               visit:((XtreamChannel)->Unit)?=null): List<XtreamChannel> = buildList {
        val bound=ids?.takeIf { it.size<=900 }.orEmpty()
        val filter = (if (includeHidden) "" else " AND s.enabled=1") +
            (if (group == null) "" else " AND s.category=?") +
            (if (bound.isEmpty()) "" else " AND s.id IN ("+bound.joinToString(",") { "?" }+")")
        val owner=guideOwner()
        val sql="""SELECT s.id,s.name,s.num,COALESCE(m.source,s.guide),s.archive,s.category,
            COALESCE(NULLIF(s.logo,''),f.logo), f.logo,g.name FROM stations s
            LEFT JOIN channel_groups g ON g.owner=s.owner AND g.id=s.category
            LEFT JOIN guide_map m ON m.owner=? AND m.station=s.id
            LEFT JOIN feeds f ON f.owner=? AND f.id=COALESCE(m.source,s.guide)
            WHERE s.owner=?$filter ORDER BY s.rowid LIMIT ? OFFSET ?"""
        val args=listOfNotNull(owner,owner,scope,group)+bound+listOf(limit.toString(),offset.toString())
        readableDatabase.rawQuery(sql,args.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val id=c.getString(0)
                if (ids!=null && id !in ids) continue
                val row=XtreamChannel(id,c.getString(1),c.getString(2).ifEmpty { null },
                    c.getString(3),c.getInt(4),c.getString(5),c.getString(6)?.ifEmpty { null },
                    c.getString(7)?.takeIf { it.isNotEmpty() && it!=c.getString(6) },c.getString(8).orEmpty())
                if (visit==null) add(row) else visit(row)
            }
        }
    }

    fun refreshChannels(a: XtreamAccount,g: XtreamGroup,valid: ()->Boolean = { true }): Int {
        val selection=LiveSelection.current(app,scope)
        val known=savedGroups().filter { it.id!=null }
        val groups=if (known.isEmpty() && g.id==null) XtreamClient().groups(a).also {
            if (!valid()) throw InterruptedException()
            saveGroups(it)
        } else known
        val labels=groups.associate { it.id.orEmpty() to it.name }
        return replaceChannels(g.id,valid={ valid() && selection==LiveSelection.current(app,scope) },
            publish={ db -> if (g.id==null) mark(db,"selection",selection.code) }) { batch ->
            XtreamClient().channels(a,g,labels,selection) { batch.add(it) }
        }
    }

    fun guideIds(matcher: GuideMatcher?=null): Set<String>? {
        val ids=hashSetOf<String>()
        // The only hidden rows retained on disk are individual M3U favourites.
        if (!scope.startsWith("m3u_") && app.xtream()?.scope==scope) {
            for (station in LiveFavourites.read(app)) {
                matcher?.station(station.id,station.name,station.guideId)
                station.guideId.takeIf { it.isNotBlank() }?.let(ids::add)
                rules.source(station).takeIf { it.isNotBlank() }?.let(ids::add)
            }
        }
        readableDatabase.rawQuery("SELECT s.id,s.guide,s.name,COALESCE(g.name,s.category) FROM stations s LEFT JOIN channel_groups g ON g.owner=s.owner AND g.id=s.category WHERE s.owner=?",arrayOf(scope)).use { c ->
            while (c.moveToNext()) {
                val station=XtreamChannel(c.getString(0),c.getString(2),null,c.getString(1))
                matcher?.station(station.id,station.name,station.guideId,c.getString(3).orEmpty())
                if (station.guideId.isNotBlank()) ids.add(station.guideId)
                rules.source(station).takeIf { it.isNotBlank() }?.let { ids.add(it) }
            }
        }
        return ids
    }

    fun loadChannels(a: XtreamAccount, g: XtreamGroup, force: Boolean = false): List<XtreamChannel> {
        // Return saved groups immediately. Startup refresh is independent of browsing.
        if (!force && channelCount(g.id)>0) return channels(g.id)
        refreshChannels(a,g)
        return channels(g.id)
    }

    private fun fromFeed(feed: String, from: Long, to: Long): List<XtreamProgramme> = buildList {
        readableDatabase.rawQuery("SELECT title,start,end_time FROM programmes WHERE owner=? AND feed=? AND start<? AND end_time>? ORDER BY start LIMIT 300",
            arrayOf(if (feed.startsWith("x")) guideOwner() else scope,feed,to.toString(),from.toString())).use { c ->
            while (c.moveToNext()) add(XtreamProgramme(c.getString(0),c.getLong(1),c.getLong(2)))
        }
    }

    internal data class Coverage(val group: String,var total: Int=0,var now: Int=0,
        var day: Int=0,var noId: Int=0,var logo: Int=0) {
        fun label()="$group  ·  $total channels  ·  $now now  ·  $day today  ·  $noId missing ID  ·  $logo logo links"
    }

    /** Explicit local audit. Check the active XMLTV slot and the short-guide cache
     * using the same channel overrides as the timeline, without fetching a stream. */
    fun coverage(at: Long=epochNow()): List<Coverage> {
        val groups=linkedMapOf<String,Coverage>()
        val owner=guideOwner()
        val query="SELECT EXISTS(SELECT 1 FROM programmes WHERE owner=? AND feed=? AND start<? AND end_time>?)"
        readableDatabase.compileStatement(query).use { statement ->
            var offset=0
            while (true) {
                val page=channels(offset=offset,limit=256)
                for (c in page) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val row=groups.getOrPut(c.groupId) { Coverage(c.groupName.ifBlank { c.groupId.ifBlank { "Other" } }) }
                    val start=at-rules.offset(c)
                    val id=rules.source(c)
                    fun has(key: String,feed: String,seconds: Long): Boolean {
                        statement.bindString(1,key)
                        statement.bindString(2,feed)
                        statement.bindLong(3,start+seconds)
                        statement.bindLong(4,start)
                        return statement.simpleQueryForLong()!=0L
                    }
                    fun covered(seconds: Long)=(id.isNotBlank() && has(owner,"x$id",seconds)) ||
                        (id==c.guideId && has(scope,"s${c.id}",seconds))
                    row.total++
                    if (id.isBlank()) row.noId++
                    if (!c.logo.isNullOrBlank() || !c.guideLogo.isNullOrBlank()) row.logo++
                    val active=covered(1)
                    if (active) row.now++
                    if (active || covered(86400)) row.day++
                }
                if (page.size<256) break
                offset+=page.size
            }
        }
        if (guideOwner()!=owner) throw XtreamError("The guide updated. Check coverage again.")
        return groups.values.sortedBy { it.now.toDouble()/it.total }
    }

    fun window(c: XtreamChannel, from: Long, to: Long): List<XtreamProgramme> {
        val id = rules.source(c)
        val imported = if (id.isBlank()) emptyList() else fromFeed("x$id",from,to)
        if (id != c.guideId) return imported
        val short=fromFeed("s${c.id}",from,to)
        if (imported.isEmpty() || short.isEmpty()) return imported.ifEmpty { short }
        return (imported + short.filter { p -> imported.none { p.start<it.end && it.start<p.end } }).sortedBy { it.start }
    }

    fun listings(channel: XtreamChannel, now: Long, fetch: () -> List<XtreamProgramme>): List<XtreamProgramme> {
        val key = "s${channel.id}"
        val cached = window(channel,now,now+172800)
        if (rules.source(channel) != channel.guideId ||
            cached.isNotEmpty() && rules.source(channel).isNotBlank() &&
                fromFeed("x${rules.source(channel)}",now,now+1).isNotEmpty()) return cached
        val age = now-stamp(key)
        if (stamp(key) > 0 && age in 0L..(if (cached.isEmpty()) 119L else 599L)) return cached
        val fresh = try { fetch().filter { it.end > now && it.end > it.start }.take(12) }
        catch (e: Exception) {
            if (e is InterruptedException) throw e
            transaction { mark(it,key,if (cached.isEmpty()) now else now-480) }
            return cached.ifEmpty { throw e }
        }
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        transaction { db ->
            db.delete("programmes","owner=? AND feed=? AND end_time<?",arrayOf(scope,key,(now-7*86400).toString()))
            if (fresh.isNotEmpty()) db.delete("programmes","owner=? AND feed=? AND end_time>?",arrayOf(scope,key,now.toString()))
            for (p in fresh) db.execSQL("INSERT OR REPLACE INTO programmes VALUES(?,?,?,?,?)",
                arrayOf<Any>(scope,key,p.start,p.end,p.title.take(320)))
            mark(db,key,now)
        }
        return if (fresh.isEmpty()) cached else window(channel,now,now+172800)
    }

    fun findProgrammes(stations: List<XtreamChannel>,term: String,now: Long,range: ListingRange=ListingRange.DAY): List<Airing> {
        if (range==ListingRange.CHANNELS || stations.isEmpty()) return emptyList()
        val replay=range==ListingRange.REPLAY
        val from=if (replay) now-604800 else now
        val to=when(range) {
            ListingRange.THREE_DAYS -> now+259200
            ListingRange.REPLAY -> now
            ListingRange.LIVE -> now+1
            else -> now+86400
        }
        val feeds = mutableMapOf<String,MutableList<XtreamChannel>>()
        for (channel in stations) {
            val source = rules.source(channel)
            if (source.isNotBlank()) feeds.getOrPut("x$source") { mutableListOf() }.add(channel)
            if (source == channel.guideId) feeds.getOrPut("s${channel.id}") { mutableListOf() }.add(channel)
        }
        val result = mutableListOf<Pair<XtreamChannel,XtreamProgramme>>()
        val search = searchText(term)
        if (search.isBlank()) return emptyList()
        val order=if (replay) "DESC" else "ASC"
        readableDatabase.rawQuery("SELECT feed,title,start,end_time FROM programmes WHERE ((owner=? AND feed LIKE 'x%') OR (owner=? AND feed LIKE 's%')) AND end_time>? AND start<? ORDER BY start $order",
            arrayOf(guideOwner(),scope,(from-43200L).toString(),(to+43200L).toString())).use { cursor ->
            while (result.size<400 && cursor.moveToNext()) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val channels = feeds[cursor.getString(0)] ?: continue
                val title = cursor.getString(1)
                if (!searchText(title).contains(search)) continue
                val programme = XtreamProgramme(title,cursor.getLong(2),cursor.getLong(3))
                for (channel in channels) {
                    val shifted = programme.shift(rules.offset(channel))
                    if (shifted.end>from && shifted.start<to &&
                        (!replay || shifted.end<=now && channel.canReplay(programme,now))) result.add(channel to shifted)
                    if (result.size>=400) break
                }
            }
        }
        // Archive durations and time corrections can differ for simultaneous feeds.
        if (replay) return result.distinctBy { it.first.id to it.second.start }.map { (channel,show) ->
            Airing(show,listOf(channel))
        }.sortedByDescending { it.programme.start }
        return GuideWindow.group(result.asSequence())
    }

    fun suggest(name: String): List<Pair<String,String>> {
        val words = searchText(name).split(" ").filter { it.isNotEmpty() }
        val numbers = words.filter { it.all(Char::isDigit) }
        val hits = mutableListOf<Triple<Int,String,String>>()
        readableDatabase.rawQuery("SELECT id,name FROM feeds WHERE owner=?",arrayOf(guideOwner())).use { cursor ->
            while (cursor.moveToNext()) {
                val label = cursor.getString(1)
                val parts = searchText(label).split(" ")
                if (numbers.isNotEmpty() && parts.filter { it.all(Char::isDigit) } != numbers) continue
                val score = parts.intersect(words.toSet()).size
                if (score > 0) hits += Triple(score,cursor.getString(0),label)
            }
        }
        return hits.sortedByDescending { it.first }.take(24).map { it.second to it.third }
    }

    fun importGuide(account: XtreamAccount,valid: ()->Boolean = { true }) =
        importGuide(account.xmlUrl(),account.zone,valid,account.username,account.password)

    fun importGuide(url: String,zoneName: String,valid: ()->Boolean = { true },vararg secrets: String): Int {
        val selection=LiveSelection.current(app,scope)
        if (stamp("xml_selection")==selection.code && epochNow()-stamp("xml") in 0L..599L) return stamp("xml_rows").toInt()
        return replaceGuide({ valid() && selection==LiveSelection.current(app,scope) }) { batch ->
            val ids=batch.matchStations()
            ProviderData.read(url,true) { input -> batch.parse(input,ZoneId.of(zoneName),url,ids,*secrets) }
        }
    }

    companion object {
        private val series = DateTimeFormatter.ofPattern("uuuuMMddHHmmss",Locale.ROOT).withResolverStyle(java.time.format.ResolverStyle.STRICT)
        fun xmlTime(raw: String?, fallback: ZoneId): Long = runCatching {
            val text = raw.orEmpty().trim()
            if (text.getOrNull(4)=='-') {
                val iso=text.replace(' ','T')
                return@runCatching runCatching { java.time.OffsetDateTime.parse(iso).toEpochSecond() }
                    .getOrElse { LocalDateTime.parse(iso).atZone(fallback).toEpochSecond() }
            }
            val digits=text.takeWhile { it.isDigit() }
            val local = LocalDateTime.parse(if (digits.length==12) digits+"00" else digits, series)
            val offset = text.drop(digits.length).trim()
            if (offset.isBlank()) local.atZone(fallback).toEpochSecond()
            else local.toEpochSecond(if (offset=="UTC" || offset=="GMT") ZoneOffset.UTC else ZoneOffset.of(offset))
        }.getOrDefault(0L)
    }
}

