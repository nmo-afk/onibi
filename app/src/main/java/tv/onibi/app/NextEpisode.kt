package tv.onibi.app

import android.content.Context
import android.content.SharedPreferences

internal const val REPLAY_EPISODE="replay_episode"
internal const val REPLAY_HANDOFF="replay_handoff"
internal const val RUN_NUMBER="episode_run"
internal const val ANIME_ADVANCE="continue_anime"
internal const val DIRECT_ADVANCE="continue_native"

internal enum class EndChoice { DEFAULT, FINISH, CANCEL }
internal data class EpisodeOptions(
    val prompt: Boolean, val autoplay: Boolean, val seconds: Int,
    val confirmEvery: Int, val skip: Boolean, val online: Boolean
) {
    fun confirmation(run: Int) = confirmEvery>0 && run>=confirmEvery
    fun automatic(run: Int, choice: EndChoice, shown: Boolean) =
        prompt && shown && when (choice) {
            EndChoice.CANCEL -> false
            EndChoice.FINISH -> true
            EndChoice.DEFAULT -> autoplay && !confirmation(run)
        }
    fun nextRun(run: Int) = if (confirmation(run)) 1 else (run+1).coerceAtMost(10000)

    companion object {
        fun read(p: SharedPreferences,anime: Boolean,manual: Boolean): EpisodeOptions {
            val tv=p.getBoolean("autoplay_episode",true)
            val canStart=if (anime) p.getBoolean("autoplay_anime",tv) else tv
            return EpisodeOptions(p.getBoolean("next_prompt",true),
                !manual && canStart && p.getBoolean("next_automatic",true),
                p.getInt("next_seconds",0).takeIf { it in 10..90 } ?: 0,
                p.getInt("still_every",5).coerceIn(0,20),
                p.getBoolean("skip_controls",true),p.getBoolean("online_segments",true))
        }
    }
}

internal data class FollowingEpisode(
    val name: String, val caption: String, val tv: PlaybackTitle?=null,
    val anime: Int?=null, val number: Int=0
)

/** Never jump a gap, special, different edition or unconfirmed air date. */
internal fun follows(current: PlaybackTitle,next: PlaybackTitle,finale: Boolean=false): Boolean {
    val season=current.season ?: return false
    val number=current.episode ?: return false
    if (season<=0 || number<=0 || !next.series || next.released!=true || current.released==false ||
        current.anime!=null || next.anime!=null || current.mapping!=null || next.mapping!=null ||
        current.imdbId!=next.imdbId || current.imdbId.isBlank() ||
        (current.tmdbId!=null && next.tmdbId!=null && current.tmdbId!=next.tmdbId) ||
        (current.releaseYear!=null && next.releaseYear!=null && current.releaseYear!=next.releaseYear)) return false
    return if (finale) next.season==season+1 && next.episode==1
        else next.season==season && next.episode==number+1
}

/** Metadata only. No source, magnet, file, stream URL or TorBox client is used by this resolver. */
internal class NextEpisodeLookup(private val app: Context,private val owner: String?,
                                 private val replay:Boolean=false) {
    private val progress=LocalProgress(app,owner)
    private val trakt=TraktClient(app)
    private val tmdb=TmdbClient(app)

    private fun checkViewer() {
        if (Thread.currentThread().isInterrupted || trakt.connectionKey()!=owner) throw InterruptedException()
    }

    fun anime(id: Int,n: Int,viewer: String?,name: String,verified: Int?,label: String?): FollowingEpisode? {
        checkViewer()
        if (id<=0 || n !in 1 until 10000 || AniListClient(app).connectionKey()!=viewer) return null
        val next=n+1
        if (verified!=null && verified!=next) return null
        if (!replay && AnimeProgress(app).read(id)[next]?.done==true) return null
        val guide=if (verified==null) AniListClient(app).guide(id,viewer) else null
        if (guide!=null && (guide.film || guide.released(next)!=true)) return null
        checkViewer()
        if (AniListClient(app).connectionKey()!=viewer) return null
        val episode=guide?.names?.get(next) ?: label?.cleanLabel(120)?.takeIf(String::isNotBlank)
        return FollowingEpisode(guide?.entry?.title ?: name,
            listOfNotNull("AniList episode $next",episode).joinToString("   ·   "),anime=id,number=next)
    }

    fun tv(current: PlaybackTitle): FollowingEpisode? {
        val season=current.season?.takeIf { it>0 } ?: return null
        val number=current.episode?.takeIf { it>0 } ?: return null
        if (current.anime!=null || !AnimeBinding.permits(app,current)) return null
        checkViewer()
        val name=Edition.name(current)
        val show=PlaybackTitle(name,"",current.imdbId,releaseYear=current.releaseYear,tmdbId=current.tmdbId)
        fun target(next: PlaybackTitle,finale: Boolean=false): FollowingEpisode? {
            if (!follows(current,next,finale) || (!replay && progress.finished(next)) || !AnimeBinding.permits(app,next)) return null
            return FollowingEpisode(name,"S${next.season} E${next.episode}   ·   ${next.title}",tv=next)
        }

        progress.cachedFollowing(current)?.let { return target(it) }
        val id=current.tmdbId?.takeIf { it>0 && tmdb.connected }
        if (owner==null && id==null) return null
        fun fetch(s: Int): List<PlaybackTitle> {
            checkViewer()
            return if (owner!=null) trakt.episodes(show,s,expected=owner)
                else tmdb.episodes(requireNotNull(id),show,s,uniqueOnly=true)
        }
        val thisSeason=fetch(season)
        if (thisSeason.singleOrNull { it.episode==number }==null) return null
        val adjacent=thisSeason.singleOrNull { it.episode==number+1 }
        if (adjacent!=null) return target(adjacent)
        // A partial season page cannot establish a season boundary on its own.
        if (thisSeason.any { (it.episode ?: 0)>number }) return null
        checkViewer()
        val seasons=if (owner!=null) trakt.seasonDetails(show,expected=owner) else tmdb.seasonDetails(requireNotNull(id))
        if (seasons.singleOrNull { it.number==season }?.count!=number ||
            seasons.none { it.number==season+1 }) return null
        return fetch(season+1).singleOrNull { it.episode==1 }?.let { target(it,true) }
    }
}
