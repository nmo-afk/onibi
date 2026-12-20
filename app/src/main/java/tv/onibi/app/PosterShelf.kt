package tv.onibi.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/** Keep the remote selection in one predictable place with the previous card still visible. */
internal class PosterShelf(private val track: LinearLayout) : HorizontalScrollView(track.context) {
    constructor(context: Context) : this(LinearLayout(context))

    private var motion: ValueAnimator? = null
    private val easing = DecelerateInterpolator()

    init {
        isFocusable = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(track, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
    }

    // The normal scroll view also tries to reveal the focus at the far edge on the next layout.
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int = 0

    override fun requestChildFocus(child: View?, focused: View?) {
        super.requestChildFocus(child, focused)
        if (focused?.parent === track) align(focused, animate = !isLayoutRequested)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        track.focusedChild?.let { align(it, animate = false) }
    }

    private fun align(card: View, animate: Boolean) {
        if (width == 0 || card.width == 0) return
        val anchor = track.getChildAt((track.indexOfChild(card)-1).coerceAtLeast(0)) ?: card
        val step = anchor.width + (anchor.layoutParams as LinearLayout.LayoutParams).marginEnd
        val end = shelfOffset(card.left, step, track.width, width)
        motion?.cancel()
        motion = null
        if (end == scrollX) return
        // Large jumps, repeated keys and short rows should never leave focus beyond the window.
        if (!animate || BrowsePerformance.light || card.left < scrollX || card.right > scrollX + width) {
            scrollTo(end, 0)
            return
        }
        val animator = ValueAnimator.ofInt(scrollX, end).apply {
            duration = 135
            interpolator = easing
            addUpdateListener { scrollTo(it.animatedValue as Int, 0) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { motion = null }
            })
        }
        motion = animator
        animator.start()
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        motion = null
        super.onDetachedFromWindow()
    }
}
