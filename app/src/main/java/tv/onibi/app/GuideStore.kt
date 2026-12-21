package tv.onibi.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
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
    fun key(title: String) = Sports.normalize(title).replace(quality, "").replace(versus, "v")
        .replace(Regex(" +"), " ").trim().ifBlank { Sports.normalize(title) }

    fun group(entries: Sequence<Pair<XtreamChannel,XtreamProgramme>>): List<Airing> {
        val buckets = linkedMapOf<Pair<String,Long>, Pair<XtreamProgramme,LinkedHashMap<String,XtreamChannel>>>()
        for ((c,p) in entries) {
            val row = buckets.getOrPut(key(p.title) to p.start) { p to linkedMapOf() }
            row.second[c.id] = c
        }
        return buckets.values.map { Airing(it.first, it.second.values.toList()) }.sortedBy { it.programme.start }
    }

    fun sports(rows: Map<XtreamChannel, List<XtreamProgramme>>, now: Long, category: Sport = Sport.MINE): List<Airing> =
        group(rows.asSequence().flatMap { (channel, shows) ->
            shows.asSequence().filter { it.end > now && it.start <= now + 86400 && category in it.categories }
                .map { channel to it }
        })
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
    SQLiteOpenHelper(context.applicationContext, "guide.db", null, 3) {
    val rules = GuideRules(context, scope)
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE programmes(owner TEXT, feed TEXT, start INTEGER, end_time INTEGER, title TEXT, PRIMARY KEY(owner,feed,start))")
        db.execSQL("CREATE INDEX by_time ON programmes(owner,end_time)")
        db.execSQL("CREATE TABLE feeds(owner TEXT,id TEXT,name TEXT,PRIMARY KEY(owner,id))")
        db.execSQL("CREATE TABLE freshness(owner TEXT,id TEXT,at_time INTEGER, PRIMARY KEY(owner,id))")
        db.execSQL("CREATE TABLE stations(owner TEXT,id TEXT,name TEXT,num TEXT,guide TEXT,archive INTEGER,category TEXT,logo TEXT, PRIMARY KEY(owner,id))")
        db.execSQL("CREATE TABLE catalog(owner TEXT,kind TEXT,id TEXT,name TEXT,year INTEGER,ext TEXT,imdb TEXT,tmdb TEXT,category TEXT, PRIMARY KEY(owner,kind,id))")
    }
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            db.execSQL("DROP TABLE IF EXISTS listings")
            onCreate(db)
        } else if (old<3) db.execSQL("ALTER TABLE stations ADD COLUMN logo TEXT")
    }

    fun <T> transaction(block: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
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
            for (table in listOf("programmes","feeds","freshness","stations","catalog"))
                db.delete(table,"owner=?",arrayOf(scope))
        }
        rules.clear()
    }

    fun stamp(id: String): Long = readableDatabase.rawQuery(
        "SELECT at_time FROM freshness WHERE owner=? AND id=?", arrayOf(scope,id)).use {
        if (it.moveToFirst()) it.getLong(0) else 0L
    }
    fun mark(db: SQLiteDatabase, id: String, now: Long = epochNow()) {
        db.execSQL("INSERT OR REPLACE INTO freshness VALUES(?,?,?)",arrayOf<Any>(scope,id,now))
    }

    fun saveChannels(items: List<XtreamChannel>, group: String?) {
        transaction { db ->
            if (group == null) db.delete("stations","owner=?",arrayOf(scope))
            else db.delete("stations","owner=? AND category=?",arrayOf(scope,group))
            for (c in items) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                db.execSQL("INSERT OR REPLACE INTO stations VALUES(?,?,?,?,?,?,?,?)",
                    arrayOf<Any>(scope,c.id,c.name,c.number.orEmpty(),c.guideId,c.archiveDays,group ?: c.groupId,c.logo.orEmpty()))
            }
            if (group == null) db.delete("freshness","owner=? AND id LIKE 'channels:%'",arrayOf(scope))
            mark(db,"channels:${group.orEmpty()}")
        }
    }

    fun channels(group: String? = null): List<XtreamChannel> = buildList {
        val filter = if (group == null) "" else " AND category=?"
        readableDatabase.rawQuery("SELECT id,name,num,guide,archive,category,logo FROM stations WHERE owner=?$filter ORDER BY rowid",
            listOfNotNull(scope, group).toTypedArray()).use { cursor ->
            while (cursor.moveToNext()) add(XtreamChannel(cursor.getString(0),cursor.getString(1),
                cursor.getString(2).ifEmpty { null },cursor.getString(3),cursor.getInt(4),cursor.getString(5),cursor.getString(6)?.ifEmpty { null }))
        }
    }

    fun loadChannels(a: XtreamAccount, g: XtreamGroup, force: Boolean = false): List<XtreamChannel> {
        val whenSaved = maxOf(stamp("channels:${g.id.orEmpty()}"), stamp("channels:"))
        if (!force && epochNow()-whenSaved in 0L..1799L) {
            val saved = channels(g.id)
            if (saved.isNotEmpty()) return saved
        }
        val result = try { XtreamClient().channels(a,g) } catch (e: Exception) {
            if (e is InterruptedException || force) throw e
            return channels(g.id).ifEmpty { throw e }
        }
        if (result.isEmpty() && channels(g.id).isNotEmpty()) throw XtreamError("Empty channel update. Saved channels kept.")
        saveChannels(result,g.id)
        return result
    }

    private fun fromFeed(feed: String, from: Long, to: Long): List<XtreamProgramme> = buildList {
        readableDatabase.rawQuery("SELECT title,start,end_time FROM programmes WHERE owner=? AND feed=? AND start<? AND end_time>? ORDER BY start LIMIT 300",
            arrayOf(scope,feed,to.toString(),from.toString())).use { c ->
            while (c.moveToNext()) add(XtreamProgramme(c.getString(0),c.getLong(1),c.getLong(2)))
        }
    }

    fun window(c: XtreamChannel, from: Long, to: Long): List<XtreamProgramme> {
        val id = rules.source(c)
        val imported = if (id.isBlank()) emptyList() else fromFeed("x$id",from,to)
        return if (imported.isNotEmpty() || id != c.guideId) imported else fromFeed("s${c.id}",from,to)
    }

    fun listings(channel: XtreamChannel, now: Long, fetch: () -> List<XtreamProgramme>): List<XtreamProgramme> {
        val key = "s${channel.id}"
        val cached = window(channel,now,now+172800)
        if (rules.source(channel) != channel.guideId ||
            cached.isNotEmpty() && rules.source(channel).isNotBlank() &&
                fromFeed("x${rules.source(channel)}",now,now+172800).isNotEmpty()) return cached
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
        return fresh.ifEmpty { cached }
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
        readableDatabase.rawQuery("SELECT feed,title,start,end_time FROM programmes WHERE owner=? AND end_time>? AND start<? ORDER BY start $order",
            arrayOf(scope,(from-43200L).toString(),(to+43200L).toString())).use { cursor ->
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

    fun sports(stations: List<XtreamChannel>, now: Long, sport: Sport, favourites: TeamFilter): List<Airing> {
        val links = mutableMapOf<String, MutableList<XtreamChannel>>()
        for (c in stations) {
            val guide = rules.source(c)
            if (guide.isNotEmpty()) links.getOrPut("x$guide") { mutableListOf() }.add(c)
            if (guide == c.guideId) links.getOrPut("s${c.id}") { mutableListOf() }.add(c)
        }
        val results = mutableListOf<Pair<XtreamChannel,XtreamProgramme>>()
        val processed = HashSet<Pair<String,Long>>()
        val titles = HashMap<String,Boolean>()
        readableDatabase.rawQuery("SELECT feed,title,start,end_time FROM programmes WHERE owner=? AND end_time>? AND start<? ORDER BY feed DESC,start",
            arrayOf(scope,(now-43200L).toString(),(now+129600L).toString())).use { row ->
            while (row.moveToNext()) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val matched = links[row.getString(0)] ?: continue
                val title = row.getString(1)
                val include = titles.getOrPut(title) { favourites.accepts(title,sport) }
                if (!include) continue
                val p = XtreamProgramme(title,row.getLong(2),row.getLong(3))
                for (c in matched) {
                    val shifted = p.shift(rules.offset(c))
                    if (shifted.end>now && shifted.start<now+86400 && processed.add(c.id to shifted.start)) results.add(c to shifted)
                }
            }
        }
        return GuideWindow.group(results.asSequence())
    }

    fun suggest(name: String): List<Pair<String,String>> {
        val words = Sports.normalize(name).split(" ").filter { it.isNotEmpty() }
        val numbers = words.filter { it.all(Char::isDigit) }
        val hits = mutableListOf<Triple<Int,String,String>>()
        readableDatabase.rawQuery("SELECT id,name FROM feeds WHERE owner=?",arrayOf(scope)).use { cursor ->
            while (cursor.moveToNext()) {
                val label = cursor.getString(1)
                val parts = Sports.normalize(label).split(" ")
                if (numbers.isNotEmpty() && parts.filter { it.all(Char::isDigit) } != numbers) continue
                val score = parts.intersect(words.toSet()).size
                if (score > 0) hits += Triple(score,cursor.getString(0),label)
            }
        }
        return hits.sortedByDescending { it.first }.take(24).map { it.second to it.third }
    }

    /** Write the new generation atomically. A truncated document or cancellation rolls back the whole import. */
    fun importGuide(account: XtreamAccount) = importGuide(account.xmlUrl(),account.zone)

    fun importGuide(url: String, zoneName: String): Int {
        val now = epochNow()
        if (now-stamp("xml") in 0L..599L) throw XtreamError("Guide refreshed recently. Use the saved guide.")
        return ProviderData.read(url,true) { input ->
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
            parser.setInput(input,null)
            transaction { db ->
                db.delete("programmes","owner=? AND feed LIKE 'x%'",arrayOf(scope))
                db.delete("feeds","owner=?",arrayOf(scope))
                var count = 0
                var station = ""
                var start = 0L
                var end = 0L
                var entry = ""
                var title = ""
                var root = false
                var ended = false
                val zone = ZoneId.of(zoneName)
                db.compileStatement("INSERT OR REPLACE INTO programmes VALUES(?,?,?,?,?)").use { write ->
                    while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        when (parser.eventType) {
                            XmlPullParser.START_TAG -> when (parser.name) {
                                "tv" -> root = parser.depth == 1
                                "channel" -> station = parser.getAttributeValue(null,"id").orEmpty().take(200)
                                "display-name" -> if (station.isNotEmpty()) {
                                    db.execSQL("INSERT OR IGNORE INTO feeds VALUES(?,?,?)",
                                        arrayOf(scope,station,parser.nextText().take(180)))
                                    station = ""
                                }
                                "programme" -> {
                                    entry = parser.getAttributeValue(null,"channel").orEmpty().take(200)
                                    start = xmlTime(parser.getAttributeValue(null,"start"),zone)
                                    end = xmlTime(parser.getAttributeValue(null,"stop"),zone)
                                    title = ""
                                }
                                "title" -> if (entry.isNotEmpty() && title.isBlank()) title = parser.nextText().trim().take(320)
                            }
                            XmlPullParser.END_TAG -> when (parser.name) {
                                "tv" -> ended = true
                                "channel" -> station = ""
                                "programme" -> {
                                    if (entry.isNotBlank() && title.isNotBlank() && end > now-7*86400 &&
                                        start < now+3*86400 && end-start in 1L..86400L) {
                                        if (++count > 300000) throw XtreamError("Guide too large. Saved guide kept.")
                                        write.bindString(1,scope)
                                        write.bindString(2,"x$entry")
                                        write.bindLong(3,start)
                                        write.bindLong(4,end)
                                        write.bindString(5,title)
                                        write.executeInsert()
                                    }
                                    entry = ""
                                }
                            }
                        }
                        parser.next()
                    }
                }
                if (!root || !ended || count == 0) throw XtreamError("No usable guide available. Saved guide kept.")
                mark(db,"xml",now)
                count
            }
        }
    }

    companion object {
        private val series = DateTimeFormatter.ofPattern("uuuuMMddHHmmss",Locale.ROOT).withResolverStyle(java.time.format.ResolverStyle.STRICT)
        fun xmlTime(raw: String?, fallback: ZoneId): Long = runCatching {
            val text = raw.orEmpty().trim()
            val local = LocalDateTime.parse(text.take(14), series)
            val offset = text.drop(14).trim()
            if (offset.isBlank()) local.atZone(fallback).toEpochSecond()
            else local.toEpochSecond(ZoneOffset.of(offset))
        }.getOrDefault(0L)
    }
}

