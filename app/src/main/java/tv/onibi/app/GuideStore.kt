package tv.onibi.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal data class Airing(val programme: XtreamProgramme, val channels: List<XtreamChannel>)

internal object GuideWindow {
    private val favourite = Regex("""(?i)\b(liverpool|lfc|49ers|niners|formula\s*(one|1)|f1)\b""")
    private val excluded = Regex("""(?i)\b(highlights?|replay|repeat|classic|recap|review|women|u\d\d|youth|academy|documentary)\b""")

    fun sports(rows: Map<XtreamChannel, List<XtreamProgramme>>, now: Long): List<Airing> =
        rows.flatMap { (channel, shows) ->
            shows.filter { it.end > now && it.start <= now + 24 * 3600 &&
                favourite.containsMatchIn(it.title) && !excluded.containsMatchIn(it.title) }
                .map { it to channel }
        }.groupBy { (show, _) -> show.title.trim().lowercase() to show.start }
            .values.map { group -> Airing(group.first().first, group.map { it.second }.distinctBy { it.id }) }
            .sortedBy { it.programme.start }
}

// One connected Xtream account per installation. Clear listings when credentials change.
internal class GuideStore(context: Context) : SQLiteOpenHelper(context, "guide.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE listings(channel TEXT, title TEXT, start INTEGER, end_time INTEGER, fetched INTEGER)")
        db.execSQL("CREATE INDEX guide_window ON listings(channel, end_time)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    fun clear() { writableDatabase.delete("listings", null, null) }

    fun listings(channel: XtreamChannel, now: Long, fetch: () -> List<XtreamProgramme>): List<XtreamProgramme> {
        val db = writableDatabase
        val cached = mutableListOf<XtreamProgramme>()
        var fetched = 0L
        db.rawQuery("SELECT title,start,end_time,fetched FROM listings WHERE channel=? AND end_time>? ORDER BY start",
            arrayOf(channel.id, now.toString())).use { cursor ->
            while (cursor.moveToNext()) {
                cached += XtreamProgramme(cursor.getString(0), cursor.getLong(1), cursor.getLong(2))
                fetched = cursor.getLong(3)
            }
        }
        if (cached.isNotEmpty() && now - fetched in 0L..599L) return cached
        val fresh = try { fetch().filter { it.end > now }.take(12) }
            catch (e: Exception) { if (cached.isEmpty()) throw e else return cached }
        db.beginTransaction()
        try {
            db.delete("listings", "channel=? OR end_time<=? OR fetched<?",
                arrayOf(channel.id, now.toString(), (now - 86400).toString()))
            for (p in fresh) db.execSQL("INSERT INTO listings VALUES(?,?,?,?,?)",
                arrayOf<Any>(channel.id, p.title, p.start, p.end, now))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return fresh
    }
}
