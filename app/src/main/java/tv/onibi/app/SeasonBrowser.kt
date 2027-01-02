package tv.onibi.app

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.StateListDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

internal fun orderedSeasons(raw: List<SeasonDetails>,specials: Boolean): List<SeasonDetails> {
    val all=raw.filter { it.number>=0 }.distinctBy { it.number }.sortedBy { it.number }
    val regular=all.filter { it.number>0 }
    return if (regular.isEmpty()) all else regular+all.filter { specials && it.number==0 }
}

/** The rail and the episode column remain mounted. Only their visible rows have views. */
internal class SeasonBrowser(
    private val host: Activity,private val tv: TvStyle,private val name: String,
    val seasons: List<SeasonDetails>,private val options: EpisodeDisplay,
    private val load: (Int)->Unit,private val select: (EpisodeLine)->Unit,
    private val actions: ((EpisodeLine)->Unit)?=null,
    private val back: ()->Unit
) {
    fun seasonDone()=lines.any { !it.upcoming } && lines.all { it.upcoming || it.watched }
    var information:(()->MediaItem)?=null
    private var infoRail:InformationRail?=null
    var startOnInformation=false
    val showingInformation get()=infoRail?.visible==true
    var seasonMenu: ((Int)->Unit)?=null
    private val root=tv.column()
    private val rail=ListView(host)
    private val episodes=ListView(host)
    private val summary=tv.label("",14,tv.muted)
    private val info=tv.label("",16,tv.muted)
    private val count=tv.label("",14,tv.accent,true)
    private val jump=tv.control("Jump to episode")
    private val resume=tv.control("My episode")
    private val exit=tv.control("Back")
    private val positions=mutableMapOf<Int,String>()
    private var lines=emptyList<EpisodeLine>()
    private var preview: Runnable?=null
    private var enterWhenReady=false
    private var loading=false
    private var closed=false
    private var keyOnOpen: String?=null
    private var revision=0
    var season=-1
        private set
    val selected get()=lines.getOrNull(episodes.selectedItemPosition)
    private val highlighted get()=seasons.getOrNull(rail.selectedItemPosition)?.number ?: season
    private val railAdapter=object : BaseAdapter() {
        override fun getCount()=seasons.size
        override fun getItem(position: Int)=seasons[position]
        override fun getItemId(position: Int)=getItem(position).number.toLong()
        override fun hasStableIds()=true
        override fun getView(position: Int,convert: View?,parent: ViewGroup): View {
            val item=getItem(position)
            val active=item.number==season && infoRail?.visible!=true
            val row=(convert as? TextView) ?: tv.label("",15,tv.text,true).apply {
                layoutParams=AbsListView.LayoutParams(-1,tv.dp(51))
                gravity=Gravity.CENTER_VERTICAL
                setPadding(tv.dp(12),0,tv.dp(6),0)
                maxLines=1
                ellipsize=TextUtils.TruncateAt.END
            }
            row.text=if (item.number==0) "Specials" else "Season ${item.number}"
            row.contentDescription=item.label
            row.background=StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_selected),tv.shape(0xff493955.toInt(),10,0xffffd476.toInt(),2))
                addState(intArrayOf(),tv.shape(if (active) 0xff403252.toInt() else tv.panel,10,
                    if (active) tv.accent else Color.TRANSPARENT))
            }
            return row
        }
    }
    private val episodeAdapter=object : BaseAdapter() {
        override fun getCount()=lines.size
        override fun getItem(position: Int)=lines[position]
        override fun getItemId(position: Int)=position.toLong()
        override fun getView(position: Int,convert: View?,parent: ViewGroup): View =
            ((convert as? EpisodeCard) ?: EpisodeCard(host,tv,options)).apply { bind(getItem(position)) }
    }

    private fun list(view: ListView,adapter: BaseAdapter) {
        view.isFocusable=true
        view.isFocusableInTouchMode=true
        view.divider=null
        view.dividerHeight=tv.dp(6)
        view.setCacheColorHint(Color.TRANSPARENT)
        view.selector=ColorDrawable(Color.TRANSPARENT)
        view.overScrollMode=View.OVER_SCROLL_NEVER
        view.adapter=adapter
    }

    fun display(initial: Int,restore: String?=null) {
        check(seasons.isNotEmpty())
        root.background=OnibiBackdrop()
        root.setPadding(tv.dp(30),tv.dp(18),tv.dp(30),tv.dp(12))
        val heading=tv.row()
        val labels=tv.column()
        labels.addView(tv.label(name,27,tv.text,true).apply { setSingleLine(); ellipsize=TextUtils.TruncateAt.END })
        summary.setSingleLine()
        summary.ellipsize=TextUtils.TruncateAt.END
        labels.addView(summary,tv.wrap().apply { topMargin=tv.dp(4) })
        heading.addView(labels,LinearLayout.LayoutParams(0,-2,1f))
        for (button in listOf(resume,jump,exit)) {
            button.tag=BrowsingActivity.TOP_EDGE
            button.isFocusable=true
            button.setSingleLine()
            button.setOnKeyListener { _,key,event ->
                if (key!=KeyEvent.KEYCODE_DPAD_DOWN) false
                else {
                    if (event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) {
                        if (infoRail?.visible==true) infoRail?.button?.requestFocus()
                        else if (lines.isEmpty()) focusRail() else center(episodes.selectedItemPosition.coerceAtLeast(0))
                    }
                    true
                }
            }
            heading.addView(button,tv.wrap().apply { marginStart=tv.dp(9) })
        }
        jump.setOnClickListener { infoRail?.hide(); if (lines.isEmpty()) open(season,true) else jump() }
        resume.setOnClickListener { infoRail?.hide(); center(current()) }
        exit.setOnClickListener { back() }
        root.addView(heading,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=tv.dp(16) })
        val body=tv.row()
        list(rail,railAdapter)
        list(episodes,episodeAdapter)
        val panel=tv.column()
        info.gravity=Gravity.CENTER
        panel.addView(info,LinearLayout.LayoutParams(-1,0,1f))
        panel.addView(episodes,LinearLayout.LayoutParams(-1,0,1f))
        val footer=tv.row()
        val media=information
        if (media!=null) infoRail=InformationRail(host,tv,body,panel,media).also { it.mount(rail,options.railWidth) { visible ->
            if (visible) { enterWhenReady=false; cancelPreview() }
            summary.visibility=if (visible) View.GONE else View.VISIBLE
            footer.visibility=if (visible) View.GONE else View.VISIBLE
            railAdapter.notifyDataSetChanged()
        } }
        else {
            body.addView(rail,LinearLayout.LayoutParams(tv.dp(options.railWidth),-1).apply { marginEnd=tv.dp(14) })
            body.addView(panel,LinearLayout.LayoutParams(0,-1,1f))
        }
        root.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        footer.addView(tv.label(if (actions!=null) "Left  ·  Seasons      Select  ·  Open      Menu  ·  Options"
            else "Left  ·  Seasons      Select  ·  Open      Menu  ·  Jump",13,tv.muted).apply {
            setSingleLine(); ellipsize=TextUtils.TruncateAt.END
        },LinearLayout.LayoutParams(0,-2,1f))
        footer.addView(count,tv.wrap())
        root.addView(footer,LinearLayout.LayoutParams(-1,-2).apply { topMargin=tv.dp(8) })
        rail.onItemSelectedListener=listener { index ->
            cancelPreview()
            val n=seasons.getOrNull(index)?.number ?: return@listener
            if (rail.hasFocus() && n!=season) {
                enterWhenReady=false
                if (options.followSeason) {
                    preview=Runnable {
                        if (!closed && rail.hasFocus() && highlighted==n && root.isAttachedToWindow) open(n,false)
                    }.also { root.postDelayed(it,300) }
                }
            }
        }
        rail.setOnItemClickListener { _,_,p,_ -> open(seasons[p].number,true) }
        rail.setOnItemLongClickListener { _,_,p,_ -> seasonMenu?.invoke(seasons[p].number); true }
        rail.setOnKeyListener { _,code,event ->
            when {
                code==KeyEvent.KEYCODE_MENU && seasonMenu!=null -> pressed(event) { seasonMenu?.invoke(highlighted) }
                code==KeyEvent.KEYCODE_DPAD_RIGHT -> pressed(event) { open(highlighted,true) }
                code==KeyEvent.KEYCODE_DPAD_UP && rail.selectedItemPosition==0 -> pressed(event) { cancelPreview(); infoRail?.button?.requestFocus() ?: top() }
                code==KeyEvent.KEYCODE_DPAD_LEFT -> true
                else -> false
            }
        }
        episodes.onItemSelectedListener=listener { index ->
            if (index in lines.indices) count.text="${index+1} / ${lines.size}"
        }
        episodes.setOnItemClickListener { _,view,pos,_ ->
            val row=lines.getOrNull(pos)
            if (row!=null && row.key==view.tag && !closed) {
                if (row.upcoming) Toast.makeText(host,"This episode hasn’t aired yet.",Toast.LENGTH_SHORT).show()
                else select(row)
            }
        }
        episodes.setOnItemLongClickListener { _,_,p,_ ->
            lines.getOrNull(p)?.let { actions?.invoke(it) }
            true
        }
        episodes.setOnKeyListener { _,code,event ->
            when {
                code==KeyEvent.KEYCODE_DPAD_LEFT -> pressed(event) { focusRail() }
                code==KeyEvent.KEYCODE_DPAD_UP && episodes.selectedItemPosition==0 -> pressed(event) { top() }
                code==KeyEvent.KEYCODE_MENU -> pressed(event) {
                    val row=selected
                    if (actions!=null && row!=null) actions.invoke(row) else jump()
                }
                else -> false
            }
        }
        host.setContentView(root)
        val at=seasons.indexOfFirst { it.number==initial }.coerceAtLeast(0)
        // A ListView in touch mode can take focus while still hiding the selected row.
        rail.requestFocusFromTouch()
        rail.setSelection(at)
        keyOnOpen=restore
        val showInfo=startOnInformation && infoRail!=null
        open(seasons[at].number,!showInfo)
        if (showInfo) infoRail?.startOnInformation()
    }

    private fun pressed(event: KeyEvent,block: ()->Unit): Boolean {
        if (event.action==KeyEvent.ACTION_DOWN && event.repeatCount==0) block()
        return true
    }

    private fun listener(onSelect: (Int)->Unit)=object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?,view: View?,position: Int,id: Long) { onSelect(position) }
        override fun onNothingSelected(parent: AdapterView<*>?)=Unit
    }

    private fun top() {
        cancelPreview()
        enterWhenReady=false
        (if (jump.isEnabled) jump else exit).requestFocus()
    }
    private fun focusRail() {
        cancelPreview()
        enterWhenReady=false
        selected?.let { positions[season]=it.key }
        rail.requestFocusFromTouch()
        rail.setSelection(seasons.indexOfFirst { it.number==season }.coerceAtLeast(0))
    }
    fun backToRail(): Boolean {
        if (infoRail?.back()==true) return true
        if (!episodes.hasFocus()) return false
        focusRail()
        return true
    }

    private fun current()=lines.indexOfFirst { it.current }.takeIf { it>=0 }
        ?: lines.indexOfFirst { !it.watched && !it.upcoming }.coerceAtLeast(0)

    private fun center(position: Int) {
        if (position !in lines.indices || closed) return
        episodes.requestFocusFromTouch()
        episodes.setSelectionFromTop(position,((episodes.height-tv.dp(options.height))/2).coerceAtLeast(0))
        count.text="${position+1} / ${lines.size}"
    }

    fun jump() {
        if (lines.isEmpty()) return
        val input=EditText(host).apply {
            inputType=InputType.TYPE_CLASS_NUMBER
            hint=selected?.number?.toString()
        }
        AlertDialog.Builder(host).setTitle("Go to episode").setView(input).setOnKeyListener(RemoteGuard())
            .setPositiveButton("Go") { _,_ ->
                val n=input.text.toString().toIntOrNull()
                val position=lines.indexOfFirst { it.number==n }
                if (position<0) Toast.makeText(host,"Choose a listed episode.",Toast.LENGTH_SHORT).show()
                else center(position)
            }.setNegativeButton("Cancel",null).show()
    }

    private fun cancelPreview() {
        preview?.let { root.removeCallbacks(it) }
        preview=null
    }

    fun open(n: Int,enter: Boolean,restore: String?=null) {
        if (closed || seasons.none { it.number==n }) return
        infoRail?.hide()
        cancelPreview()
        if (restore!=null) keyOnOpen=restore
        if (n==season && loading) { enterWhenReady=enter; return }
        if (n==season && lines.isNotEmpty()) {
            if (enter) center(lines.indexOfFirst { it.key==(restore ?: positions[n]) }.takeIf { it>=0 }
                ?: episodes.selectedItemPosition.takeIf { it in lines.indices } ?: current())
            keyOnOpen=null
            return
        }
        selected?.let { positions[season]=it.key }
        if (season>=0 && restore==null) keyOnOpen=null
        season=n
        revision++
        enterWhenReady=enter
        loading=true
        lines=emptyList()
        episodeAdapter.notifyDataSetChanged()
        railAdapter.notifyDataSetChanged()
        if (highlighted!=n) rail.setSelection(seasons.indexOfFirst { it.number==n })
        jump.isEnabled=false
        resume.isEnabled=false
        count.text=""
        val details=seasons.first { it.number==n }
        summary.text=details.label
        info.text=if (!options.synopsis || options.hideSpoilers || details.overview.isNullOrBlank())
            "Loading episodes…" else "Loading episodes…\n\n${details.overview}"
        info.visibility=View.VISIBLE
        episodes.visibility=View.GONE
        load(n)
    }

    /** A late metadata refresh may add stills, but must never change the user's cursor. */
    fun present(n: Int,items: List<EpisodeLine>,error: String?=null) {
        if (closed || season!=n) return
        val wasLoading=loading
        // The first art refresh can arrive before the initial focus runnable.
        val oldKey=if (wasLoading || enterWhenReady) keyOnOpen ?: positions[n] else selected?.key ?: positions[n]
        val oldTop=episodes.selectedView?.top
        loading=false
        keyOnOpen=null
        val token=++revision
        lines=items
        episodeAdapter.notifyDataSetChanged()
        val empty=lines.isEmpty()
        jump.isEnabled=true
        jump.text=if (empty) "Retry" else "Jump to episode"
        resume.isEnabled=!empty
        resume.alpha=if (empty) .5f else 1f
        info.visibility=if (empty) View.VISIBLE else View.GONE
        episodes.visibility=if (empty) View.GONE else View.VISIBLE
        if (empty) {
            enterWhenReady=false
            info.text=error ?: "No episodes were listed for this season."
            count.text=""
            return
        }
        val label=if (n==0) "Specials" else "Season $n"
        val done=lines.count { it.watched }
        val future=lines.count { it.upcoming }
        summary.text="$label   ·   $done of ${lines.size} watched"+if (future>0) "   ·   $future upcoming" else ""
        val target=items.indexOfFirst { it.key==oldKey }.takeIf { it>=0 } ?: if (options.autoFocus) current() else 0
        positions[n]=items[target].key
        count.text="${target+1} / ${items.size}"
        episodes.post {
            if (closed || token!=revision || !episodes.isAttachedToWindow) return@post
            val enter=enterWhenReady
            enterWhenReady=false
            if (enter && infoRail?.visible!=true && root.hasFocus() && (!rail.hasFocus() || highlighted==n)) center(target)
            else if (wasLoading || !episodes.hasFocus() || selected?.key==oldKey)
                episodes.setSelectionFromTop(target,oldTop ?: ((episodes.height-tv.dp(options.height))/2).coerceAtLeast(0))
        }
    }

    fun close() {
        closed=true
        cancelPreview()
        revision++
    }
}
