package tv.onibi.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.View
import androidx.core.graphics.PathParser

/** Resolution-independent artwork for browse tiles and the corresponding spotlight. */
internal class CollectionArt(context: Context,item: MediaItem,private val hero: Boolean=false,private val centered:Boolean=false) : View(context) {
    private val key=searchText(item.title)
    private val mark=when {
        item.kind==ItemKind.SEARCH -> LENS
        item.id=="shortcut/later" -> HEART
        item.id=="shortcut/next" || item.id=="shortcut/continue" -> TV
        item.id=="shortcut/apps" -> HOUSE
        item.id=="shortcut/files" -> LIST
        item.id=="shortcut/torbox" -> PLANET
        item.id=="shortcut/catalogue" -> FILM
        item.id=="shortcut/setup" -> STARS
        item.id.startsWith("decade/") || "season" in key || "year" in key || "newest" in key -> CALENDAR
        item.id.startsWith("language/") -> GLOBE
        item.id.startsWith("certificate/") -> SHIELD
        item.id.startsWith("provider/") || item.id.startsWith("network/") -> TV
        item.id=="sort/name" -> LIST
        "mystery" in key || "detective" in key -> LENS
        "action" in key || "thriller" in key || "superhero" in key -> BOLT
        "adventure" in key -> PEAKS
        "romance" in key || "favourite" in key -> HEART
        "fantasy" in key || "magic" in key || "supernatural" in key -> STARS
        "sci" in key || "space" in key || "mecha" in key -> PLANET
        "horror" in key -> GHOST
        "comedy" in key -> SMILE
        "drama" in key || "theatre" in key -> MASK
        "animation" in key || "anime" in key || "kids" in key -> CAT
        "music" in key -> NOTE
        "documentary" in key || "reality" in key -> CAMERA
        "war" in key || "crime" in key -> SHIELD
        "family" in key || "slice of life" in key -> HOUSE
        "sport" in key || "popular" in key -> CUP
        "history" in key || "historical" in key -> HISTORY
        "western" in key || "rated" in key -> STAR
        "talk" in key || "news" in key -> TALK
        else -> FILM
    }
    private val path=PathParser.createPathFromPathData(mark)!!
    private val color=palette[Math.floorMod(key.hashCode(),palette.size)]
    private val stroke=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style=Paint.Style.STROKE
        strokeCap=Paint.Cap.ROUND
        strokeJoin=Paint.Join.ROUND
        strokeWidth=1.65f
        color=this@CollectionArt.color
    }
    init {
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
        background=GradientDrawable(GradientDrawable.Orientation.TR_BL,
            intArrayOf((color and 0xffffff) or 0x49000000,0x13100d16))
    }
    override fun onDraw(canvas: Canvas) {
        val size=if (hero) minOf(height*.58f,width*.38f) else minOf(height*.42f,width*.30f)
        val x=if (centered) (width-size)/2 else if (hero) width*.65f-size/2 else height*.13f
        val y=if (hero || centered) (height-size)/2 else height*.10f
        canvas.save()
        canvas.translate(x,y)
        canvas.scale(size/24f,size/24f)
        canvas.drawPath(path,stroke)
        canvas.restore()
    }
    companion object {
        private val palette=intArrayOf(0xffffc89a.toInt(),0xffacdfed.toInt(),0xffd6c2ff.toInt(),
            0xff99e6cf.toInt(),0xffffabc5.toInt(),0xffb7caff.toInt())
        private const val LENS="M17 10 A7 7 0 1 1 3 10 A7 7 0 1 1 17 10 M15 15 L21 21"
        private const val TV="M2 5 H22 V18 H2 Z M8 21 H16 M10 9 L15 11.5 10 14 Z"
        private const val GLOBE="M22 12 A10 10 0 1 1 2 12 A10 10 0 1 1 22 12 M2 12 H22 M12 2 Q3 12 12 22 Q21 12 12 2"
        private const val CALENDAR="M3 5 H21 V21 H3 Z M3 10 H21 M8 3 V7 M16 3 V7 M8 15 H11 M15 15 H16"
        private const val BOLT="M14 2 L4 14 H11 L10 22 20 10 H13 Z"
        private const val PEAKS="M2 20 L10 4 18 20 Z M7 10 L10 12 13 10 M14 12 L17 8 22 20 H18"
        private const val HEART="M12 21 L4 13 C-2 6 7 0 12 7 C17 0 26 6 20 13 Z"
        private const val STARS="M10 5 Q10 13 2 14 Q10 14 10 22 Q11 14 18 14 Q11 13 10 5 Z M18 2 V9 M14.5 5.5 H21.5"
        private const val PLANET="M20 12 A8 8 0 1 1 4 12 A8 8 0 1 1 20 12 M5 11 C-10 25 35 4 19 9"
        private const val GHOST="M4 21 V10 A8 8 0 0 1 20 10 V21 L16 18 12 21 8 18 Z M9 9 V11 M15 9 V11"
        private const val SMILE="M22 12 A10 10 0 1 1 2 12 A10 10 0 1 1 22 12 M8 10 V9 M16 10 V9 M7 14 Q12 21 17 14"
        private const val MASK="M3 3 Q12 7 21 3 L20 13 Q19 19 12 22 Q5 19 4 13 Z M7 10 L10 11 M14 11 L17 10 M9 17 Q12 13 15 17"
        private const val CAT="M3 13 L4 3 9 7 H15 L20 3 21 13 C21 24 3 24 3 13 Z M8 12 V13 M16 12 V13 M11 16 H13"
        private const val NOTE="M9 17 A3 3 0 1 1 6 14 H9 V5 L21 2 V15 A3 3 0 1 1 18 12 H21 M9 9 L21 6"
        private const val CAMERA="M2 6 H15 V18 H2 Z M15 10 L22 6 V18 L15 14 M6 10 H8"
        private const val SHIELD="M12 2 L21 6 Q21 17 12 22 Q3 17 3 6 Z M8 11 L11 14 16 9"
        private const val HOUSE="M2 11 L12 3 22 11 M5 9 V21 H10 V14 H14 V21 H19 V9"
        private const val CUP="M6 3 H18 V8 Q18 15 12 15 Q6 15 6 8 Z M6 5 H2 Q2 12 7 12 M18 5 H22 Q22 12 17 12 M12 15 V21 M7 21 H17"
        private const val HISTORY="M2 8 L12 2 22 8 Z M5 11 V18 M12 11 V18 M19 11 V18 M2 21 H22"
        private const val STAR="M12 2 L15 9 22 10 17 15 18 22 12 18 6 22 7 15 2 10 9 9 Z"
        private const val TALK="M3 4 H21 V17 H10 L5 22 V17 H3 Z M7 9 H17 M7 13 H13"
        private const val LIST="M8 5 H21 M8 12 H18 M8 19 H14 M3 5 H4 M3 12 H4 M3 19 H4"
        private const val FILM="M3 3 H21 V21 H3 Z M7 3 V21 M17 3 V21 M3 9 H7 M3 15 H7 M17 9 H21 M17 15 H21 M7 12 H17"
    }
}
