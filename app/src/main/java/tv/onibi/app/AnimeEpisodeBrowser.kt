package tv.onibi.app

import android.app.Activity
import android.graphics.Color
import android.text.TextUtils
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView

/** ListView recycles the visible rows. Jumping directly to 1,100 never builds 1,099 buttons. */
internal class AnimeEpisodeBrowser(
    private val host: Activity,private val tv: TvStyle,private var guide: AnimeGuide,
    private val marks: Map<Int,AnimeMark>,private val focus: Int,
    private val select: (Int)->Unit,private val jump: ()->Unit
) {
    private var infoRail:InformationRail?=null
    fun closeInformation()=infoRail?.back()==true
    val showingInformation get()=infoRail?.visible==true
    private fun media()=ConnectedShelfLoader(host.applicationContext).media(guide.entry)
    var optionsFor: ((Int)->Unit)?=null
    var change: ((Int,Boolean)->Unit)?=null
    private fun menu(n: Int) {
        val mark=marks[n]
        val watched=mark?.done ?: (n<=guide.watched)
        val choices=linkedMapOf<String,()->Unit>()
        if (change!=null && n<=guide.last) {
            choices[WatchActions.label(watched)]={
                WatchActions.confirm(host,"Episode $n",watched,true,false) { change?.invoke(n,!watched) }
            }
            choices["Play"]={ select(n) }
            choices["Sources and episode details"]={ optionsFor?.invoke(n) ?: select(n) }
        }
        WatchActions.watchlist(host,media(),choices)
        choices["Jump to episode"]=jump
        android.app.AlertDialog.Builder(host).setTitle("Episode $n").setOnKeyListener(RemoteGuard())
            .setItems(choices.keys.toTypedArray()) { _,index -> choices.values.elementAt(index)() }
            .setNegativeButton("Cancel",null).show()
    }
    private val options=EpisodeDisplay(host)
    private val current = guide.focus(marks)
    private val count = guide.rows(marks,focus)
    private val list = ListView(host)
    val selected get() = (list.selectedItemPosition+1).takeIf { it in 1..count } ?: focus

    fun details(updated: AnimeGuide) {
        if (updated.entry.id!=guide.entry.id || !list.isAttachedToWindow) return
        guide=updated
        (list.adapter as? BaseAdapter)?.notifyDataSetChanged()
    }
    var startOnInformation=false
    fun display() {
        val season=tv.control("Season 1").apply {
            isFocusable=true
            setSingleLine()
            ellipsize=TextUtils.TruncateAt.END
            setOnClickListener { infoRail?.hide(); center(selected) }
            setOnKeyListener { _,key,event ->
                if (key==KeyEvent.KEYCODE_DPAD_UP) {
                    if (event.action==KeyEvent.ACTION_DOWN) infoRail?.button?.requestFocus()
                    true
                } else if (key!=KeyEvent.KEYCODE_DPAD_RIGHT) false else {
                    if (event.action==KeyEvent.ACTION_DOWN) performClick()
                    true
                }
            }
        }
        val root = tv.column().apply {
            background=OnibiBackdrop()
            setPadding(tv.dp(42),tv.dp(24),tv.dp(42),tv.dp(16))
        }
        val item = guide.entry
        root.addView(tv.label(item.title,30,tv.text,true).apply {
            setSingleLine()
            ellipsize=TextUtils.TruncateAt.END
        })
        val summary = listOfNotNull("AniList",item.year?.toString(),guide.total?.let { "$it episodes" },
            if (guide.last==0) "Upcoming" else if (guide.watched>=guide.last || (current==guide.last && marks[current]?.done==true))
                "Caught up" else "Continue at $current",
            if (!guide.refreshed) "Using saved details" else null).joinToString("   ·   ")
        root.addView(tv.label(summary,15,tv.muted),tv.wrap().apply { topMargin=tv.dp(5) })
        val bar = tv.row()
        fun button(label: String,click: ()->Unit) {
            val b = tv.control(label).apply {
                isFocusable=true
                tag=BrowsingActivity.TOP_EDGE
                setPadding(tv.dp(14),tv.dp(6),tv.dp(14),tv.dp(6))
                setOnClickListener { infoRail?.hide(); click() }
            }
            bar.addView(b,tv.wrap().apply { marginEnd=tv.dp(10) })
        }
        button("Jump to episode") { jump() }
        if (guide.last>0) button("My episode") { center(current) }
        root.addView(bar,tv.wrap().apply { topMargin=tv.dp(10); bottomMargin=tv.dp(10) })
        list.apply {
            divider=null
            dividerHeight=tv.dp(5)
            isFocusable=true
            isFocusableInTouchMode=true
            isVerticalScrollBarEnabled=true
            setCacheColorHint(Color.TRANSPARENT)
            setSelector(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            adapter = object : BaseAdapter() {
                override fun getCount() = this@AnimeEpisodeBrowser.count
                override fun getItem(position: Int) = position+1
                override fun getItemId(position: Int) = position+1L
                override fun hasStableIds() = true
                override fun getView(position: Int,convert: View?,parent: ViewGroup): View {
                    val row=(convert as? EpisodeCard) ?: EpisodeCard(host,tv,options)
                    val n=position+1
                    val mark=marks[n]
                    val percent=mark?.percent
                    val title=guide.names[n] ?: "Episode $n"
                    val watched=percent==null && n<=guide.last && (mark?.done ?: (n<=guide.watched))
                    row.bind(EpisodeLine("anilist/${item.id}/$n",n,title,plot=guide.plots[n],still=guide.pictures[n],
                        fallback=item.backdropUrl ?: item.posterUrl,percent=percent,watched=watched,
                        current=n==current && n<=guide.last && !watched,upcoming=n>guide.last,airDate=guide.airDate(n)))
                    return row
                }
            }
            setOnItemClickListener { _,_,pos,_ -> select(pos+1) }
            setOnItemLongClickListener { _,_,pos,_ -> menu(pos+1); true }
            setOnKeyListener { _,code,event ->
                if (code==KeyEvent.KEYCODE_DPAD_LEFT) {
                    if (event.action==KeyEvent.ACTION_DOWN) season.requestFocus()
                    true
                } else if (code==KeyEvent.KEYCODE_MENU) {
                    if (event.action==KeyEvent.ACTION_UP) menu(selected)
                    true
                } else false
            }
        }
        val body=tv.row()
        infoRail=InformationRail(host,tv,body,list,::media).also { it.mount(season,options.railWidth,singleSeason=true) { visible ->
            bar.visibility=if(visible) View.GONE else View.VISIBLE
            root.getChildAt(root.childCount-1)?.visibility=if (visible) View.GONE else View.VISIBLE
        } }
        root.addView(body,LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
        root.addView(tv.label("Select to play   ·   Menu for options   ·   Back to return",13,tv.muted),
            tv.wrap().apply { topMargin=tv.dp(8) })
        host.setContentView(root)
        if (startOnInformation) {
            list.setSelection(focus.coerceIn(1,count)-1)
            infoRail?.startOnInformation()
        } else center(focus)
    }

    private fun center(n: Int) {
        list.post {
            if (!list.isAttachedToWindow) return@post
            list.requestFocusFromTouch()
            list.setSelectionFromTop(n.coerceIn(1,count)-1, ((list.height-tv.dp(options.height))/2).coerceAtLeast(0))
        }
    }
}
