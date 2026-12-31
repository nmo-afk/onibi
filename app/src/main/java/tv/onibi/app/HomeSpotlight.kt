package tv.onibi.app

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.util.Locale

/** Keep the same button and labels attached when art or metadata arrives. */
internal class HomeSpotlight(private val tv: TvStyle, background: Int) {
    val shell = tv.artwork("spotlight", background)
    val action = tv.control("Details", primary = true)
    private val text = tv.column()
    private val kicker = tv.label("", 14, tv.accent, true)
    private val title = tv.label("", 41, bold = true)
    private val subtitle = tv.label("", 15, tv.muted, true)
    private val summary = tv.label("", 15)
    private val sampleArt = shell.getChildAt(0)
    private val images = FrameLayout(shell.context)
    private val panelColor = 0xff100d16.toInt()
    private val sampleScrim = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(0xfa100d16.toInt(), 0xd8100d16.toInt(), 0x10100d16))
    private val backdropScrim = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(panelColor, panelColor, 0xee100d16.toInt(), 0xbd100d16.toInt(), 0x36100d16, 0x04100d16))
    private val scrim = View(shell.context)
    private var installed: Artwork? = null
    private var installedTile: String? = null
    private var compact: Boolean? = null
    private var reserved=-1
    private var pending: Runnable? = null
    var displayed: MediaItem? = null
        private set

    init {
        tv.outlineClip(shell, 14)
        kicker.letterSpacing=.055f
        title.letterSpacing=-.018f
        summary.setLineSpacing(0f,1.08f)
        // Carry the backdrop under the synopsis with a directional fade for legibility.
        val imageWidth = (shell.resources.configuration.screenWidthDp - 68).coerceAtLeast(2) * 2 / 3
        shell.addView(images, FrameLayout.LayoutParams(tv.dp(imageWidth), MATCH_PARENT, Gravity.END))
        shell.addView(scrim, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        for (label in listOf(kicker, title, subtitle, summary, action)) {
            label.ellipsize = TextUtils.TruncateAt.END
            label.maxLines = 1
            text.addView(label, tv.wrap())
        }
        val width = minOf(575, ((shell.resources.configuration.screenWidthDp - 68)*.60f).toInt().coerceAtLeast(240))
        shell.addView(text, FrameLayout.LayoutParams(tv.dp(width), WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START))
    }

    private var waiting:Runnable?=null
    private fun cancelReveal() {
        waiting?.let(shell::removeCallbacks)
        waiting=null
        shell.animate().cancel()
    }

    // Allocate the final header height in the same layout pass as the row change.
    // Painting it later must not move the selected card or its heading.
    fun prepare(card:View,align:()->Unit,paint:()->Unit) {
        cancelReveal()
        pending?.let(shell::removeCallbacks)
        pending=null
        displayed=null
        shell.alpha=0f
        resize(true)
        waiting=Runnable {
            waiting=null
            if (!card.isAttachedToWindow || !card.isFocused || !shell.isAttachedToWindow) return@Runnable
            align()
            val visible=android.graphics.Rect()
            if (!card.getGlobalVisibleRect(visible) || visible.height()<card.height-1) return@Runnable
            paint()
            shell.alpha=0f
            shell.animate().alpha(1f).setDuration(125).start()
        }.also { shell.postDelayed(it,155) }
    }

    fun hide() {
        cancelReveal()
        pending?.let(shell::removeCallbacks)
        pending=null
        displayed=null
        shell.visibility=View.GONE
    }

    private fun resize(browsing:Boolean) {
        shell.visibility=View.VISIBLE
        pending?.let(shell::removeCallbacks)
        pending = null
        val reserve=if (NowPlaying.summary!=null) 54 else 0
        if (compact != browsing || reserved!=reserve) {
            reserved=reserve
            compact = browsing
            val lp = shell.layoutParams
            val height = shell.resources.configuration.screenHeightDp
            val small = height < 590
            // Keep the entire focused poster and heading below the preview.
            val available=(height-reserve-if (small) 120 else 130).coerceAtLeast(150)
            lp.height=tv.dp(if (browsing) minOf((height*.54f).toInt(),(height-reserve-306).coerceAtLeast(135))
                else minOf(2*(height-338).coerceIn(202,285),available))
            images.layoutParams=images.layoutParams.apply {
                width=if (browsing) tv.dp((shell.resources.configuration.screenWidthDp-68).coerceAtLeast(2)*2/3)
                    else MATCH_PARENT
            }
            shell.layoutParams = lp
            title.textSize = if (browsing) 32f else if (small) 32f else 39f
            title.maxLines = if (browsing) 1 else 2
            summary.maxLines = if (browsing) 4 else 5
            summary.textSize = if (small) 14f else 16f
            action.visibility = if (browsing) View.GONE else View.VISIBLE
            subtitle.visibility = if (browsing) View.GONE else View.VISIBLE
            text.setPadding(tv.dp(24), tv.dp(5), tv.dp(15), tv.dp(5))
            for (label in listOf(title, subtitle, summary, action)) {
                label.layoutParams = (label.layoutParams as LinearLayout.LayoutParams).apply {
                    topMargin = tv.dp(if (browsing || small) 4 else 7)
                }
            }
        }
    }
    fun show(item: MediaItem, source: String, browsing: Boolean) {
        cancelReveal()
        resize(browsing)
        shell.alpha=1f
        // Focus and the action must refer to the same title even on a fast key repeat.
        displayed = item
        val tile=item.kind==ItemKind.SEARCH || (item.kind==ItemKind.CATEGORY && item.id!="loading" && item.id!="setup")
        sampleArt.visibility = if (item.fromAccount || tile) View.GONE else View.VISIBLE
        scrim.background = if (item.fromAccount || tile) backdropScrim else sampleScrim
        val score = item.rating?.takeIf { it > 0.0 }?.let { String.format(Locale.ROOT, "★ %.1f", it) }
        kicker.text = if (browsing) listOfNotNull(score,item.year?.toString(),source).joinToString("  ·  ") else source
        title.text = item.title
        if (browsing && item.kind==ItemKind.EPISODE && item.subtitle.isNotBlank())
            kicker.text=listOf(item.subtitle,source).joinToString("   ·   ")
        if (!browsing) {
            val rating = item.rating?.takeIf { it > 0.0 }?.let { String.format(Locale.ROOT, "★ %.1f", it) }
            subtitle.text = listOfNotNull(item.subtitle.takeIf(String::isNotBlank), rating).joinToString("  ·  ")
        }
        summary.text = item.description.ifBlank { if (browsing && item.kind!=ItemKind.EPISODE) item.subtitle else "" }
        summary.visibility=if (summary.text.isEmpty()) View.GONE else View.VISIBLE
        val art = Artwork.spotlight(item)
        val tileKey=item.id.takeIf { tile }
        if (art == installed && tileKey==installedTile) {
            images.alpha = 1f
            return
        }
        // Hide the outgoing scene during fast navigation. Do not build views for passed titles.
        images.alpha = 0f
        val update = Runnable {
            pending = null
            installed = art
            installedTile=tileKey
            images.removeAllViews()
            if (tile) {
                images.addView(CollectionArt(shell.context,item,hero=true),
                    FrameLayout.LayoutParams(MATCH_PARENT,MATCH_PARENT))
            } else if (art.choices.isNotEmpty()) {
                images.addView(TmdbArtworkView(shell.context, art, ArtRole.SPOTLIGHT),
                    FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            }
            images.alpha = 1f
        }
        pending = update
        update.run()
    }

    // A quick Select can detach Home inside the delay. Restore only the current selection.
    fun resumeArtwork() {
        pending?.let {
            shell.removeCallbacks(it)
            it.run()
        }
    }

    fun detach() {
        cancelReveal()
        pending?.let(shell::removeCallbacks)
    }
}
