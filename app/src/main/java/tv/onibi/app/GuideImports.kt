package tv.onibi.app

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteFullException
import android.util.Xml
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** Each writer owns an invisible set of rows. Network reads never hold a write transaction. */
private val importing=ConcurrentHashMap.newKeySet<String>()
private fun <T> importing(key: String,work: ()->T): T {
    if (!importing.add(key)) throw XtreamError("An update is already running. You can keep using the saved guide.")
    try {
        return work()
    } catch (_: SQLiteFullException) {
        throw XtreamError("Storage is full. The previous list and guide are still available.")
    } finally {
        importing.remove(key)
    }
}

private fun checkImport(valid: ()->Boolean) {
    if (Thread.currentThread().isInterrupted || !valid()) throw InterruptedException()
}

internal class ChannelBatch(private val store: GuideStore, private val group: String?,
                            private val writeLinks: ((String,String)->Unit)?) {
    private data class Row(val station: XtreamChannel,val link: String?,val alternate: String?,val enabled: Boolean)
    private val rows=ArrayList<Row>(256)
    private var part=0
    fun add(station: XtreamChannel,link: String?=null,alternate: String?=null,enabled: Boolean=true) {
        require((writeLinks==null)==(link==null))
        rows.add(Row(station,link,alternate,enabled))
        if (rows.size==256) flush()
    }
    fun flush() {
        if (rows.isEmpty()) return
        val key=if (writeLinks==null) "" else "p${part++}"
        val links=JSONObject()
        store.transaction { db ->
            db.compileStatement("INSERT OR IGNORE INTO stations VALUES(?,?,?,?,?,?,?,?,?,?)").use { stmt ->
                for ((c,link,alternate,enabled) in rows) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    stmt.bindString(1,store.pendingStations)
                    stmt.bindString(2,c.id)
                    stmt.bindString(3,c.name)
                    stmt.bindString(4,c.number.orEmpty())
                    stmt.bindString(5,c.guideId)
                    stmt.bindLong(6,c.archiveDays.toLong())
                    stmt.bindString(7,group ?: c.groupId)
                    stmt.bindString(8,c.logo.orEmpty())
                    stmt.bindString(9,key)
                    stmt.bindLong(10,if (enabled) 1L else 0L)
                    var id=c.id
                    if (stmt.executeInsert()==-1L) {
                        // M3U can use one name for several URLs. Keep the original stable ID rule.
                        id=alternate ?: continue
                        stmt.bindString(2,id)
                        if (stmt.executeInsert()==-1L) continue
                    }
                    if (link!=null) links.put(id,link)
                }
            }
        }
        if (links.length()>0) writeLinks?.invoke(key,links.toString())
        rows.clear()
    }
}

internal fun GuideStore.replaceChannels(group: String?=null,valid: ()->Boolean={true},
        writeLinks: ((String,String)->Unit)?=null, publish: (SQLiteDatabase)->Unit={},
        read: (ChannelBatch)->Unit): Int = importing("$scope:stations") {
    val pending=arrayOf(pendingStations)
    checkImport(valid)
    writableDatabase.delete("stations","owner=?",pending)
    try {
        val batch=ChannelBatch(this,group,writeLinks)
        read(batch)
        batch.flush()
        checkImport(valid)
        transaction { db ->
            val count=android.database.DatabaseUtils.longForQuery(db,"SELECT count(*) FROM stations WHERE owner=?",pending).toInt()
            if (count==0) throw XtreamError("No matching channels. Previous channels kept. Check Manage categories.")
            if (group==null) {
                db.delete("stations","owner=?",arrayOf(scope))
                db.delete("freshness","owner=? AND id LIKE 'channels:%'",arrayOf(scope))
            } else db.delete("stations","owner=? AND category=?",arrayOf(scope,group))
            // Preserve provider order (rowid), including across batch boundaries.
            db.execSQL("UPDATE OR REPLACE stations SET owner=? WHERE owner=?",arrayOf(scope,pendingStations))
            mark(db,"channels:${group.orEmpty()}")
            checkImport(valid)
            publish(db)
            count
        }
    } catch (failure: Exception) {
        runCatching { writableDatabase.delete("stations","owner=?",pending) }
        throw failure
    }
}

internal class XmlBatch(private val store: GuideStore,private val owner: String,val now: Long) {
    private data class Entry(val id: String,val text: String,val start: Long,val end: Long,val logo: String?)
    private val rows=ArrayList<Entry>(512)
    var count=0
        private set

    private fun add(entry: Entry) {
        rows.add(entry)
        if (rows.size==512) flush()
    }
    fun flush() {
        if (rows.isEmpty()) return
        store.transaction { db ->
            db.compileStatement("INSERT OR REPLACE INTO programmes VALUES(?,?,?,?,?)").use { programme ->
                db.compileStatement("INSERT OR REPLACE INTO feeds VALUES(?,?,?,?)").use { channel ->
                    for (row in rows) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        if (row.start==0L) {
                            channel.bindString(1,owner)
                            channel.bindString(2,row.id)
                            channel.bindString(3,row.text)
                            channel.bindString(4,row.logo.orEmpty())
                            channel.executeInsert()
                        } else {
                            programme.bindString(1,owner)
                            programme.bindString(2,"x"+row.id)
                            programme.bindLong(3,row.start)
                            programme.bindLong(4,row.end)
                            programme.bindString(5,row.text)
                            programme.executeInsert()
                            count++
                        }
                    }
                }
            }
        }
        rows.clear()
    }

    private var matcher: GuideMatcher?=null
    fun matchStations(): Set<String>? {
        val index=GuideMatcher()
        matcher=index
        return store.guideIds(index)
    }
    fun publishMappings(db: android.database.sqlite.SQLiteDatabase) {
        db.compileStatement("INSERT OR REPLACE INTO guide_map VALUES(?,?,?)").use { insert ->
            insert.bindString(1,owner)
            matcher?.save { station,source ->
                insert.bindString(2,station)
                insert.bindString(3,source)
                insert.executeInsert()
            }
        }
    }

    fun parse(input: InputStream,zone: ZoneId,origin: String,allowed: Set<String>?=null,vararg secrets: String) {
        val parser=Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
        parser.setInput(input,null)
        val times=android.util.LruCache<String,Long>(2048)
        fun attr(key: String) = parser.getAttributeValue(null,key).orEmpty().trim()
        fun time(key: String): Long {
            val value=attr(key).take(48)
            return times.get(value) ?: GuideStore.xmlTime(value,zone).also { times.put(value,it) }
        }
        var root=false
        var ended=false
        var id=""
        var name=""
        var inChannel=false
        var icon: String?=null
        var start=0L
        var end=0L
        var title=""
        while (parser.eventType!=XmlPullParser.END_DOCUMENT) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            when (parser.eventType) {
                XmlPullParser.START_TAG -> when (parser.depth) {
                    1 -> {
                        if (root || parser.name!="tv") throw XtreamError("Invalid XMLTV guide. Saved guide kept.")
                        root=true
                    }
                    2 -> {
                        id=""
                        inChannel=parser.name=="channel"
                        when (parser.name) {
                            "channel" -> {
                                id=attr("id").take(200)
                                name=""
                                icon=null
                            }
                            "programme" -> {
                                val feed=attr("channel").take(200)
                                if (matcher?.accepts(feed)!=true && allowed!=null && feed !in allowed) {
                                    parser.next()
                                    continue
                                }
                                start=time("start")
                                end=time("stop")
                                // Keep the entire replay and forward browsing window, regardless of row count.
                                if (end>now-604800 && start<now+259200 && end-start in 1L..86400L)
                                    id=feed
                                title=""
                            }
                        }
                    }
                    3 -> if (id.isNotEmpty()) when (parser.name) {
                        "display-name" -> if (name.isEmpty()) name=parser.nextText().trim().take(180)
                        "icon" -> if (inChannel && icon==null) icon=StationLogos.candidate(origin,attr("src"),*secrets)
                        "title" -> if (title.isBlank()) title=parser.nextText().trim().take(320)
                    }
                }
                XmlPullParser.END_TAG -> when (parser.depth) {
                    1 -> ended=parser.name=="tv"
                    2 -> if (id.isNotEmpty()) when (parser.name) {
                        "channel" -> if (matcher?.feed(id,name)==true || allowed==null || id in allowed)
                            add(Entry(id,name.ifBlank { id },0,0,icon))
                        "programme" -> if (title.isNotEmpty()) add(Entry(id,title,start,end,null))
                    }
                }
            }
            parser.next()
        }
        if (!root || !ended) throw XtreamError("Incomplete XMLTV guide. Saved guide kept.")
    }
}

/** Flip a marker after the parser and HTTP reader both finish. A killed import stays invisible.
 * The inactive slot is reused on the next refresh. Short per-channel responses always use scope. */
internal fun GuideStore.replaceGuide(valid: ()->Boolean={true},now: Long=epochNow(),read: (XmlBatch)->Unit): Int =
    importing("$scope:guide") {
        checkImport(valid)
        val selection=LiveSelection.current(app,scope)
        val next=if (guideOwner()==scope) otherGuide else scope
        fun clearInactive() {
            transaction { db ->
                db.delete("programmes","owner=? AND feed LIKE 'x%'",arrayOf(next))
                db.delete("guide_map","owner=?",arrayOf(next))
                db.delete("feeds","owner=?",arrayOf(next))
            }
        }
        clearInactive()
        try {
            val batch=XmlBatch(this,next,now)
            read(batch)
            batch.flush()
            if (batch.count==0) throw XtreamError("No usable guide available. Saved guide kept.")
            checkImport(valid)
            transaction { db ->
                checkImport(valid)
                batch.publishMappings(db)
                mark(db,"guide_match_version",2L)
                mark(db,"xml_slot",if (next==scope) 0L else 1L)
                mark(db,"xml_rows",batch.count.toLong())
                mark(db,"xml_selection",selection.code)
                mark(db,"xml",now)
            }
            batch.count
        } catch (failure: Exception) {
            runCatching { clearInactive() }
            throw failure
        }
    }

/** Only exact IDs known to exist in the supplementary feed are eligible. Never send a
 * playlist, channel name or provider login. Skip stations with a manual or automatic
 * remap, and stations already covered by the provider's XMLTV or short guide. */
internal fun GuideStore.guideGaps(now: Long,known: Set<String>): Set<String> {
    val ids=hashSetOf<String>()
    val owner=guideOwner()
    readableDatabase.rawQuery("""SELECT s.id,s.guide FROM stations s
        WHERE s.owner=? AND s.enabled=1 AND s.guide!=''
        AND NOT EXISTS (SELECT 1 FROM guide_map m WHERE m.owner=? AND m.station=s.id)
        AND NOT EXISTS (SELECT 1 FROM programmes p WHERE p.owner=? AND p.feed='x'||s.guide
            AND p.start<? AND p.end_time>?)
        AND NOT EXISTS (SELECT 1 FROM programmes p WHERE p.owner=s.owner AND p.feed='s'||s.id
            AND p.start<? AND p.end_time>?)""",arrayOf(scope,owner,owner,(now+86400).toString(),now.toString(),
            (now+86400).toString(),now.toString())).use { c ->
        while (c.moveToNext()) {
            val id=c.getString(1)
            if (id in known && rules.source(XtreamChannel(c.getString(0),"",null,id))==id) ids+=id
        }
    }
    return ids
}

internal fun GuideStore.supplement(now: Long,valid: ()->Boolean,known: Set<String>,
        download: (XmlBatch,Set<String>)->Unit): Int = importing("$scope:guide") {
    val owner=guideOwner()
    val pending="$scope:extra"
    val ids=guideGaps(now,known)
    if (ids.isEmpty()) return@importing 0
    checkImport(valid)
    fun discard() {
        transaction { db ->
            db.delete("programmes","owner=?",arrayOf(pending))
            db.delete("feeds","owner=?",arrayOf(pending))
        }
    }
    discard()
    try {
        val batch=XmlBatch(this,pending,now)
        download(batch,ids)
        batch.flush()
        checkImport(valid)
        transaction { db ->
            checkImport(valid)
            check(guideOwner()==owner)
            // The provider can publish a short guide during the download.
            val stillMissing=guideGaps(now,ids)
            var added=0
            for (id in stillMissing) {
                db.execSQL("""INSERT OR IGNORE INTO programmes
                    SELECT ?,feed,start,end_time,title FROM programmes e WHERE e.owner=? AND feed=?
                    AND e.end_time>? AND e.start<? AND e.end_time-e.start<=43200
                    AND NOT EXISTS (SELECT 1 FROM programmes p WHERE p.owner=? AND p.feed=e.feed
                    AND p.start<e.end_time AND e.start<p.end_time)
                    AND NOT EXISTS (SELECT 1 FROM programmes p WHERE p.owner=e.owner AND p.feed=e.feed
                    AND p.start<e.start AND e.start<p.end_time)""",arrayOf<Any>(owner,pending,"x$id",now,now+172800,owner))
                val n=android.database.DatabaseUtils.longForQuery(db,"SELECT changes()",null).toInt()
                if (n==0) continue
                added+=n
                db.execSQL("INSERT OR IGNORE INTO feeds SELECT ?,id,name,logo FROM feeds WHERE owner=? AND id=?",arrayOf(owner,pending,id))
                db.execSQL("""UPDATE feeds SET logo=(SELECT logo FROM feeds WHERE owner=? AND id=?)
                    WHERE owner=? AND id=? AND COALESCE(logo,'')=''""",arrayOf(pending,id,owner,id))
            }
            checkImport(valid)
            if (added>0) mark(db,"xml_rows",stamp("xml_rows")+added)
            added
        }
    } finally { discard() }
}

internal fun GuideStore.fillGuideGaps(now: Long,valid: ()->Boolean): Int {
    val last=stamp("epg6_check")
    if (last>0 && now-last in 0L..86399 && last>=stamp("xml") && last>=stamp("channels:")) return 0
    if (!valid()) return 0
    val known=app.resources.openRawResource(R.raw.epg6_ids).bufferedReader().use { it.readLines().toSet() }
    val url="https://raw.githubusercontent.com/ferteque/Curated-M3U-Repository/refs/heads/main/epg6.xml.gz"
    val added=supplement(now,valid,known) { batch,ids ->
        val attempt=stamp("epg6_attempt")
        if (attempt>0 && now-attempt in 0L..71999) return@supplement
        transaction { mark(it,"epg6_attempt",now) }
        ProviderData.read(url,true) { batch.parse(it,java.time.ZoneOffset.UTC,url,ids) }
    }
    transaction { mark(it,"epg6_check",epochNow()) }
    return added
}
