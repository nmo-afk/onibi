package tv.onibi.app

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar

/** One account-scoped snapshot per browsing session. Never match by a title or artwork. */
internal class CardMarks(context: Context) {
    private val app=context.applicationContext
    private val local=LocalProgress(app)
    private val decisions=WatchDecisions(app)
    private val display=EpisodeDisplay(app)
    private val films by lazy { index(local.latest(false)) }
    private val episodes by lazy { index(local.latest(true)) }
    private val anime by lazy { AnimeProgress(app).recent(includeFilms=true).groupBy { it.id } }
    private val remote=hashMapOf<String,MediaItem>()
    private val next=hashSetOf<String>()

    private fun keys(imdb: String?,tmdb: Int?,kind: ItemKind,s: Int?,e: Int?) =
        listOfNotNull(imdb,tmdb?.toString()).map { "$kind/$it/$s/$e" }
    private fun keys(m: MediaItem)=if (m.id.startsWith("anilist:")) listOf(m.id)
        else keys(m.imdbId,m.tmdbId,m.kind,m.season,m.episode)
    private fun index(titles: List<PlaybackTitle>)=buildMap {
        for (t in titles) {
            if (t.anime!=null || t.absolute!=null) continue
            val kind=if (t.series) ItemKind.EPISODE else ItemKind.MOVIE
            for (key in keys(t.imdbId,t.tmdbId,kind,t.season,t.episode)) if (key !in this) put(key,t)
            if (t.series && t.progressPercent!=null)
                for (key in keys(t.imdbId,t.tmdbId,ItemKind.SHOW,null,null)) if (key !in this) put(key,t)
        }
    }
    fun update(shelves: ConnectedShelves?) {
        remote.clear()
        next.clear()
        for ((name,items) in shelves?.rows.orEmpty()) for (m in items) {
            if (m.kind==ItemKind.CATEGORY) continue
            for (key in keys(m)) {
                if (m.progressPercent!=null || m.next!=null) remote[key]=m
                if (name=="Next Episodes" || name=="Next Up") next.add(key)
            }
        }
    }

    fun state(m: MediaItem): EpisodeLine? {
        if (m.kind !in setOf(ItemKind.SHOW,ItemKind.EPISODE,ItemKind.MOVIE)) return null
        val keys=keys(m)
        val saved=keys.firstNotNullOfOrNull { remote[it] }
        var percent=m.progressPercent ?: saved?.progressPercent
        var watched=false
        var current=keys.any { it in next }
        val id=m.anime ?: m.id.substringAfter("anilist:","").toIntOrNull()
        var freshness=maxOf(m.progressTime ?: 0L,saved?.progressTime ?: 0L)
        if (id!=null) {
            val entries=anime[id].orEmpty().filter { it.at>=freshness }
            val latest=entries.filter { m.absolute==null || it.number==m.absolute }.maxByOrNull { it.at }
            freshness=maxOf(freshness,latest?.at ?: 0L)
            val at=m.next ?: saved?.next
            val total=m.total ?: saved?.total
            watched=when {
                m.absolute!=null -> latest?.let { it.percent==null } ?: (at!=null && at>m.absolute)
                m.animeFormat=="MOVIE" -> latest?.let { it.percent==null } ?: (at!=null && at>1)
                total!=null && total>0 -> (at!=null && at>total) ||
                    entries.count { it.percent==null && it.number<=total }==total
                else -> false
            }
            percent=latest?.percent ?: percent
            current=current || (at ?: 0)>1 || latest!=null
        } else {
            val map=if (m.kind==ItemKind.MOVIE) films else episodes
            val point=keys.firstNotNullOfOrNull { map[it] }
            if (point!=null && (m.imdbId==null || m.imdbId==point.imdbId) &&
                (m.progressTime ?: 0L)<=(point.updatedAt ?: 0L)) {
                freshness=maxOf(freshness,point.updatedAt ?: 0L)
                watched=m.kind!=ItemKind.SHOW && local.finished(point)
                percent=point.progressPercent
            }
        }
        decisions[m.copy(progressTime=freshness)]?.let { watched=it; percent=null; current=false }
        return EpisodeLine(m.id,m.episode ?: 1,m.title,m.season,percent=if (watched) null else percent,
            watched=watched,upcoming=m.released==false || m.animeStatus=="NOT_YET_RELEASED",current=current)
            .takeIf { it.state.isNotEmpty() }
    }

    fun draw(tv: TvStyle,shell: FrameLayout,m: MediaItem) {
        val state=state(m)
        if (tv.context is BrowsingActivity && m.kind in setOf(ItemKind.MOVIE,ItemKind.EPISODE,ItemKind.SHOW)) {
            WatchActions.bind(tv.context,shell,m,state?.watched==true)
        }
        val marker=shell.findViewWithTag<EpisodeMarker>("card:marker")
        val bar=shell.findViewWithTag<ProgressBar>("card:progress")
        if (state==null || !display.markers) marker?.visibility=View.GONE
        else {
            val badge=marker ?: EpisodeMarker(tv.context).also {
                it.tag="card:marker"
                shell.addView(it,FrameLayout.LayoutParams(tv.dp(28),tv.dp(28),Gravity.TOP or Gravity.END).apply {
                    topMargin=tv.dp(7); marginEnd=tv.dp(7)
                })
            }
            badge.entry=state
            badge.contentDescription=state.state
            badge.visibility=View.VISIBLE
        }
        val progress=state?.progress
        if (progress==null || !display.bar || state.upcoming) bar?.visibility=View.GONE
        else {
            val line=bar ?: ProgressBar(tv.context,null,android.R.attr.progressBarStyleHorizontal).also {
                it.tag="card:progress"
                it.max=100
                it.progressTintList=android.content.res.ColorStateList.valueOf(0xffffbd54.toInt())
                shell.addView(it,FrameLayout.LayoutParams(MATCH_PARENT,tv.dp(6),Gravity.BOTTOM).apply {
                    bottomMargin=tv.dp(5); marginStart=tv.dp(10); marginEnd=tv.dp(10)
                })
            }
            line.progress=progress
            line.visibility=View.VISIBLE
        }
    }
}

/** Keep a short last row aligned with the full rows. Spacers never participate in D-pad focus. */
internal fun posterWall(content: LinearLayout,tv: TvStyle,marks: CardMarks,items: List<MediaItem>,
                        bind: (FrameLayout,MediaItem)->Unit): List<List<View>> {
    val columns=CataloguePager.COLUMNS
    val width=(content.resources.configuration.screenWidthDp-84)/columns
    return items.chunked(columns).map { group ->
        val row=tv.row()
        content.addView(row,LinearLayout.LayoutParams(MATCH_PARENT,tv.dp((width*1.47).toInt().coerceAtLeast(108))).apply {
            topMargin=tv.dp(9)
        })
        fun cell()=LinearLayout.LayoutParams(0,MATCH_PARENT,1f).apply {
            marginStart=tv.dp(4); marginEnd=tv.dp(4)
        }
        val cards=group.map { m ->
            val card=tv.artwork(m.id)
            tv.focusOutline(card,10)
            val art=Artwork.forItem(m,false)
            if (art.choices.isNotEmpty()) card.addView(TmdbArtworkView(tv.context,art),MATCH_PARENT,MATCH_PARENT)
            card.addView(tv.label(m.title,if (width<130) 13 else 15,tv.text,true).apply {
                setPadding(tv.dp(8),tv.dp(23),tv.dp(8),tv.dp(12))
                background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0x00100d16,0xe8100d16.toInt(),0xff100d16.toInt()))
                maxLines=2
                ellipsize=TextUtils.TruncateAt.END
            },FrameLayout.LayoutParams(MATCH_PARENT,WRAP_CONTENT,Gravity.BOTTOM))
            card.contentDescription=listOf(m.title,m.subtitle,marks.state(m)?.state.orEmpty()).filter { it.isNotBlank() }.joinToString(", ")
            marks.draw(tv,card,m)
            bind(card,m)
            row.addView(card,cell())
            card
        }
        repeat(columns-group.size) { row.addView(android.widget.Space(tv.context),cell()) }
        cards
    }
}
