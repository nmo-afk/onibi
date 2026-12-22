package tv.onibi.app

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** ListView recycles the visible rows. Jumping directly to 1,100 never builds 1,099 buttons. */
internal class AnimeEpisodeBrowser(
    private val host: Activity,private val tv: TvStyle,private val guide: AnimeGuide,
    private val marks: Map<Int,AnimeMark>,private val focus: Int,
    private val select: (Int)->Unit,private val jump: ()->Unit
) {
    private val current = guide.focus(marks)
    private val count = guide.rows(marks,focus)
    private val list = ListView(host)
    val selected get() = (list.selectedItemPosition+1).takeIf { it in 1..count } ?: focus

    fun display() {
        val root = tv.column().apply {
            setBackgroundColor(tv.background)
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
                setOnClickListener { click() }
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
                    val row = (convert as? LinearLayout) ?: makeRow()
                    val n = position+1
                    val mark = marks[n]
                    val percent = mark?.percent?.toInt()?.coerceIn(1,94)
                    val state = when {
                        n>guide.last -> "Upcoming"
                        percent!=null -> "Resume  $percent%"
                        mark?.done==true || n<=guide.watched -> "✓  Watched"
                        n==current -> "Continue"
                        else -> ""
                    }
                    val label = guide.names[n] ?: "Episode $n"
                    (row.getChildAt(0) as TextView).text = n.toString()
                    (row.getChildAt(1) as TextView).text = label
                    (row.getChildAt(2) as TextView).text = state
                    row.alpha = if (n>guide.last) 0.62f else 1f
                    row.contentDescription = "AniList $n, $label, $state"
                    return row
                }
            }
            setOnItemClickListener { _,_,pos,_ -> select(pos+1) }
            setOnKeyListener { _,code,event ->
                if (code==KeyEvent.KEYCODE_MENU) {
                    if (event.action==KeyEvent.ACTION_UP) jump()
                    true
                } else false
            }
        }
        root.addView(list,LinearLayout.LayoutParams(MATCH_PARENT,0,1f))
        root.addView(tv.label("Select to open   ·   Menu to jump   ·   Back to return",13,tv.muted),
            tv.wrap().apply { topMargin=tv.dp(8) })
        host.setContentView(root)
        center(focus)
    }

    private fun center(n: Int) {
        list.post {
            if (!list.isAttachedToWindow) return@post
            list.requestFocus()
            list.setSelectionFromTop(n.coerceIn(1,count)-1, ((list.height-tv.dp(52))/2).coerceAtLeast(0))
        }
    }

    private fun makeRow() = tv.row().apply {
        layoutParams=android.widget.AbsListView.LayoutParams(MATCH_PARENT,tv.dp(52))
        background=StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected),tv.shape(tv.panel,10,tv.accent,3))
            addState(intArrayOf(android.R.attr.state_pressed),tv.shape(tv.panel,10,tv.accent,3))
            addState(intArrayOf(),tv.shape(tv.panel,10))
        }
        setPadding(tv.dp(10),0,tv.dp(18),0)
        addView(tv.label("",16,tv.accent,true).apply { gravity=Gravity.CENTER },
            LinearLayout.LayoutParams(tv.dp(70),WRAP_CONTENT))
        addView(tv.label("",17,tv.text,true).apply { setSingleLine(); ellipsize=TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0,WRAP_CONTENT,1f).apply { marginEnd=tv.dp(12) })
        addView(tv.label("",14,tv.accent,true),tv.wrap())
    }
}
