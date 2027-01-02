package tv.onibi.app

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.ceil

/** State travels with a parked player. No View, Activity, provider or media URL belongs here. */
internal class EpisodeState {
    @Volatile var chapters=emptyList<VideoChapter>()
    var community=EpisodeSegments()
    var readOnline=false
    var lookedUp=false
    var following: FollowingEpisode?=null
    var choice=EndChoice.DEFAULT
    var offered=false
    var dismissed: Segment?=null
    var advanced=false
    // Capture the entry state before the first progress write. Finishing an episode
    // for the first time must not turn the current play into a rewatch.
    var replay:Boolean?=null
    private var savedDuration=0L
    private var rememberedIntro: Segment?=null
    private var fromCommunity=false

    // A resume can open beyond the chapter block. Reuse only a previously validated
    // intro for this viewer, exact episode, source fingerprint and runtime.
    fun restoreIntro(p: android.content.SharedPreferences,key: String,duration: Long,online: Boolean) {
        if (duration<=0) return
        if (duration!=savedDuration) {
            savedDuration=duration
            val row=p.getString(key,null)?.split('/')
            fromCommunity=row?.getOrNull(3)=="online"
            rememberedIntro=if (row?.size==5 && row[0].toLongOrNull()==duration)
                Segment(row[1].toLongOrNull() ?: -1,row[2].toLongOrNull() ?: -1).takeIf { it.valid(duration,true) }
                else null
        }
        val intro=segments(duration,online,includeRemembered=false).intro ?: return
        val remote=local.intro==null
        if (rememberedIntro==intro && fromCommunity==remote) return
        rememberedIntro=intro
        fromCommunity=remote
        val edit=p.edit()
        if (!p.contains(key) && p.all.size>=64) p.all.minByOrNull {
            it.value.toString().substringAfterLast('/').toLongOrNull() ?: 0L
        }?.let { edit.remove(it.key) }
        val kind=if (remote) "online" else "chapter"
        edit.putString(key,"$duration/${intro.start}/${intro.end}/$kind/${epochNow()}").apply()
    }

    private var previous=emptyList<VideoChapter>()
    private var previousDuration=0L
    private var local=EpisodeSegments()

    fun segments(duration: Long,online: Boolean,includeRemembered: Boolean=true): EpisodeSegments {
        val entries=chapters
        if (entries!==previous || duration!=previousDuration) {
            previous=entries
            previousDuration=duration
            local=EpisodeChapters.segments(entries,duration)
        }
        val known=if (online) local.withFallback(community.checked(duration)).checked(duration) else local
        if (!includeRemembered || known.intro!=null || rememberedIntro==null || savedDuration!=duration ||
            (fromCommunity && !online)) return known
        val restored=known.copy(intro=rememberedIntro).checked(duration)
        return if (restored.intro!=null) restored else known
    }
}

internal enum class EpisodeAction(val label: String) {
    INTRO("Skip Intro"),OUTRO("Skip Outro"),NOW("Play Now"),FINISH("Play When Finished"),
    CANCEL("Cancel Autoplay"),STAY("Stay Here")
}

/** A non-modal player overlay. All times come from the playhead, including after pause or seek. */
internal class EpisodeOverlay(context: Context,root: FrameLayout,private val choose: (EpisodeAction)->Unit) {
    private val tv=TvStyle(context)
    private val box=tv.column().apply {
        visibility=View.GONE
    }
    private val kicker=tv.label("",8,tv.accent,true)
    private val title=tv.label("",10,tv.text,true).apply {
        maxLines=1
        ellipsize=TextUtils.TruncateAt.END
    }
    private val detail=tv.label("",8,tv.muted).apply {
        maxLines=1
        ellipsize=TextUtils.TruncateAt.END
    }
    private val actions=tv.row()
    private var buttons=emptyList<EpisodeAction>()
    private var showingNext=false
    private var passive=false
    val visible get()=box.visibility==View.VISIBLE
    val hasNext get()=visible && showingNext

    init {
        box.addView(kicker)
        box.addView(title,tv.wrap().apply { topMargin=tv.dp(2) })
        box.addView(detail,tv.wrap().apply { topMargin=tv.dp(1) })
        box.addView(actions)
        root.addView(box,FrameLayout.LayoutParams(-2,-2,Gravity.END or Gravity.TOP).apply {
            marginEnd=tv.dp(28)
            topMargin=tv.dp(24)
            bottomMargin=tv.dp(24)
        })
    }

    fun hide() {
        if (!visible) return
        box.visibility=View.GONE
        buttons=emptyList()
        passive=false
        actions.removeAllViews()
    }

    fun show(next: FollowingEpisode?,skip: EpisodeAction?,left: Long,rate: Float,ended: Boolean,
             confirm: Boolean,automatic: Boolean,transportOpen: Boolean=false) {
        if (next==null && skip==null) return hide()
        val available=buildList {
            if (next!=null) {
                add(EpisodeAction.NOW)
                if (!ended) add(EpisodeAction.FINISH)
                add(if (ended) EpisodeAction.STAY else EpisodeAction.CANCEL)
            }
            if (skip!=null && !ended) add(skip)
        }
        if (available.isEmpty()) return hide()
        if (next!=null) {
            val time=playbackTime(ceil(left.coerceAtLeast(0)/(1000.0*rate)).toLong()*1000L)
            kicker.text=when {
                transportOpen && confirm -> "Still watching?   ·   ↑  Options"
                transportOpen && automatic -> "Up next in $time   ·   ↑  Options   ·   Back to cancel"
                transportOpen -> "Next episode   ·   $time left   ·   ↑  Options"
                confirm -> "Still watching?   ·   Select to continue"
                ended -> "Episode finished   ·   Up next"
                automatic -> "Up next in $time"
                else -> "Next episode   ·   $time left   ·   Select to continue"
            }
            title.text=next.name
            detail.text=next.caption
        }
        if (available==buttons && passive==transportOpen) return
        passive=transportOpen
        val previous=buttons.getOrNull(actions.indexOfChild(actions.focusedChild))
        buttons=available
        showingNext=next!=null
        val params=box.layoutParams as FrameLayout.LayoutParams
        params.gravity=Gravity.END or if (showingNext) Gravity.TOP else Gravity.BOTTOM
        // Half the original 508 dp panel. A standalone skip keeps its normal TV size.
        box.background=tv.shape(0xd6100d1b.toInt(),if (showingNext) 7 else 14,0x40cfbcff)
        box.elevation=tv.dp(if (showingNext) 3 else 5).toFloat()
        val horizontal=tv.dp(if (showingNext) 7 else 16)
        val vertical=tv.dp(if (showingNext) 5 else 12)
        box.setPadding(horizontal,vertical,horizontal,vertical)
        params.width=if (showingNext) minOf(tv.dp(254),contextWidth()-tv.dp(56)) else -2
        box.layoutParams=params
        for (label in listOf(kicker,title,detail)) label.visibility=if (showingNext) View.VISIBLE else View.GONE
        actions.removeAllViews()
        actions.visibility=if (passive) View.GONE else View.VISIBLE
        if (passive) {
            box.visibility=View.VISIBLE
            return
        }
        actions.layoutParams=LinearLayout.LayoutParams(if (showingNext) -1 else -2,-2).apply {
            if (showingNext) topMargin=tv.dp(5)
        }
        val buttonHeight=tv.dp(if (showingNext) 20 else 40)
        val buttonRadius=if (showingNext) 10 else 20
        val sidePadding=tv.dp(if (showingNext) 2 else 18)
        for (action in available) {
            val button=tv.control(action.label).apply {
                background=android.graphics.drawable.StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_focused),tv.shape(tv.accent,buttonRadius))
                    addState(intArrayOf(),tv.shape(0x14ffffff,buttonRadius))
                }
                defaultFocusHighlightEnabled=false
                isFocusable=true
                isFocusableInTouchMode=true
                setSingleLine()
                minHeight=buttonHeight
                if (showingNext) {
                    setHorizontallyScrolling(false)
                    setAutoSizeTextTypeUniformWithConfiguration(6,if (available.size>=4) 8 else 9,1,
                        android.util.TypedValue.COMPLEX_UNIT_SP)
                } else textSize=if (contextWidth()<tv.dp(760)) 12f else 14f
                setPadding(sidePadding,0,sidePadding,0)
                setOnClickListener { if (visible && action in buttons) choose(action) }
            }
            val weight=when (action) {
                EpisodeAction.FINISH -> 1.8f
                EpisodeAction.CANCEL -> 1.48f
                EpisodeAction.OUTRO -> 1.12f
                else -> 1f
            }
            actions.addView(button,LinearLayout.LayoutParams(if (showingNext) 0 else -2,buttonHeight,
                if (showingNext) weight else 0f).apply { if (actions.childCount>0) marginStart=tv.dp(3) })
        }
        box.visibility=View.VISIBLE
        val preferred=when {
            previous!=null && previous in available && previous!=EpisodeAction.OUTRO -> previous
            confirm && !ended -> EpisodeAction.FINISH
            automatic && !ended -> EpisodeAction.FINISH
            else -> available.first()
        }
        actions.getChildAt(available.indexOf(preferred)).requestFocus()
    }

    private fun contextWidth()=tv.dp(box.resources.configuration.screenWidthDp.coerceAtLeast(320))

    fun key(event: KeyEvent): Boolean {
        if (!visible || (passive && event.keyCode!=KeyEvent.KEYCODE_BACK)) return false
        val code=event.keyCode
        if (code!=KeyEvent.KEYCODE_DPAD_LEFT && code!=KeyEvent.KEYCODE_DPAD_RIGHT &&
            code!=KeyEvent.KEYCODE_DPAD_CENTER && code!=KeyEvent.KEYCODE_BUTTON_A &&
            code!=KeyEvent.KEYCODE_ENTER && code!=KeyEvent.KEYCODE_NUMPAD_ENTER && code!=KeyEvent.KEYCODE_BACK) return false
        if (event.action!=KeyEvent.ACTION_DOWN || event.repeatCount!=0) return true
        val index=actions.indexOfChild(actions.focusedChild).coerceAtLeast(0)
        when (code) {
            KeyEvent.KEYCODE_BACK -> choose(EpisodeAction.CANCEL)
            KeyEvent.KEYCODE_DPAD_LEFT -> actions.getChildAt((index-1).coerceAtLeast(0)).requestFocus()
            KeyEvent.KEYCODE_DPAD_RIGHT -> actions.getChildAt((index+1).coerceAtMost(buttons.lastIndex)).requestFocus()
            else -> actions.getChildAt(index).performClick()
        }
        return true
    }
}
