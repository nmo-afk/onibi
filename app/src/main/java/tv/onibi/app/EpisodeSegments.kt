package tv.onibi.app

import org.json.JSONObject
import kotlin.math.abs

internal data class Segment(val start: Long,val end: Long) {
    // Keep the raw interval for chapter validation, resume storage and outro skips.
    val introTarget get()=end-1_000L
    fun canSkipIntro(position: Long) = position>=start && position<introTarget
    fun contains(position: Long) = position>=start && position<end-500
    fun valid(duration: Long,opening: Boolean): Boolean {
        if (start<0 || end<=start || end>duration+1500 || end-start !in 3_000L..600_000L) return false
        return if (opening) start<duration/2 && end<duration*3/4
            else start>=duration*3/5 && duration-start<=600_000
    }
}

internal data class EpisodeSegments(val intro: Segment?=null,val outro: Segment?=null,val creditsAt: Long?=null) {
    fun checked(duration: Long): EpisodeSegments {
        if (duration<=0) return EpisodeSegments()
        fun validate(s: Segment?,opening: Boolean) = s?.takeIf { it.valid(duration,opening) }
            ?.let { Segment(it.start,minOf(duration,it.end)) }
        val start=validate(intro,true)
        val end=validate(outro,false)
        if (start!=null && end!=null && start.end>end.start) return EpisodeSegments()
        return EpisodeSegments(start,end,creditsAt?.takeIf { it in duration*3/5 until duration })
    }

    // Validated closing chapters take precedence over online markers and defaults.
    fun promptAt(duration: Long,seconds: Int,anime: Boolean=false): Long {
        outro?.let { return it.start }
        creditsAt?.let { return it }
        // Round up to the first millisecond at 90% for anime or 95% otherwise.
        if (seconds==0) return duration-duration/(if (anime) 10 else 20)
        return (duration-minOf(duration/(if (anime) 10 else 3),seconds*1000L)).coerceAtLeast(0)
    }

    fun withFallback(other: EpisodeSegments) = EpisodeSegments(intro ?: other.intro,outro ?: other.outro,creditsAt ?: other.creditsAt)
}

/** Optional, public metadata only. Never give these services credentials, names or stream URLs. */
internal object CommunitySegments {
    private val pauseUntil=java.util.concurrent.ConcurrentHashMap<String,Long>()

    fun read(title: PlaybackTitle?,mal: Int?,animeNumber: Int?,duration: Long): EpisodeSegments {
        val anime=animeNumber!=null
        val host=if (anime) "api.aniskip.com" else "api.introdb.app"
        val path=when {
            anime && mal!=null && mal>0 && animeNumber in 1..10000 ->
                "/v2/skip-times/$mal/$animeNumber?types=op&types=ed&types=mixed-ed&episodeLength=0"
            !anime && title!=null && title.anime==null && title.series && title.imdbId.matches(Regex("tt[0-9]{7,8}")) ->
                "/segments?imdb_id=${title.imdbId}&season=${title.season}&episode=${title.episode}"
            else -> return EpisodeSegments()
        }
        if (epochNow()<(pauseUntil[host] ?: 0L) || Thread.currentThread().isInterrupted) return EpisodeSegments()
        val response=OnibiHttp.request("https://$host$path",followRedirects=false,indexSearch=true)
        if (response.code==429) pauseUntil[host]=epochNow()+maxOf(60L,response.retryAfterSeconds ?: 60L)
        if (response.code!=200 || response.body.length>64_000) return EpisodeSegments()
        val body=JSONObject(response.body)
        return if (anime) aniSkip(body,duration) else introDb(body,requireNotNull(title),duration)
    }

    fun introDb(body: JSONObject,title: PlaybackTitle,duration: Long): EpisodeSegments {
        if (body.optString("imdb_id")!=title.imdbId || body.optInt("season")!=title.season ||
            body.optInt("episode")!=title.episode || body.optString("media_type")!="tv" ||
            body.optBoolean("is_movie")) return EpisodeSegments()
        fun segment(key: String): Segment? {
            if (body.optBoolean("no_$key")) return null
            val data=body.optJSONObject(key) ?: return null
            if (data.has("confidence") && data.optDouble("confidence") !in 0.5..1.0) return null
            return Segment(data.optLong("start_ms",-1),data.optLong("end_ms",-1))
        }
        val outro=segment("outro")
        val post=body.optJSONObject("post_credits")?.optLong("start_ms",-1) ?: -1
        val safe=if (outro!=null && post>=0) outro.copy(end=minOf(post,outro.end)) else outro
        return EpisodeSegments(segment("intro"),safe).checked(duration)
    }

    fun aniSkip(body: JSONObject,duration: Long): EpisodeSegments {
        val results=body.optJSONArray("results") ?: return EpisodeSegments()
        if (!body.optBoolean("found") || results.length()>50) return EpisodeSegments()
        fun segment(kind: String): Segment? {
            return (0 until results.length()).mapNotNull { i ->
                val row=results.optJSONObject(i) ?: return@mapNotNull null
                if (row.optString("skipType")!=kind) return@mapNotNull null
                val length=row.optDouble("episodeLength")
                if (length.isFinite() && length>0 && abs(length*1000-duration)>5_000) return@mapNotNull null
                val span=row.optJSONObject("interval") ?: return@mapNotNull null
                val from=span.optDouble("startTime")
                val to=span.optDouble("endTime")
                if (!from.isFinite() || !to.isFinite()) return@mapNotNull null
                Segment((from*1000).toLong(),(to*1000).toLong())
            }.distinct().singleOrNull()
        }
        val mixed=segment("mixed-ed")
        val credits=segment("ed")
        // Never skip mixed ending material. Only prompt at its start.
        val normal=EpisodeSegments(segment("op"),credits).checked(duration)
        return if (normal.outro==null && mixed?.valid(duration,false)==true)
            normal.copy(creditsAt=mixed.start) else normal
    }
}
