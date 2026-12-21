package tv.onibi.app

import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.util.Locale

/** Only file metadata goes on screen. A playback URL is requested after selection. */
internal fun TvStyle.torBoxRow(file: StreamChoice, resolution: String, hints: String?, failure: String?): FrameLayout {
    val line = row()
    val title = file.fileName.ifBlank { file.label }.cleanLabel(240)
    val size = file.bytes?.takeIf { it > 0 }?.let {
        if (it >= 1_073_741_824L) String.format(Locale.US,"%.2f GB",it / 1_073_741_824.0)
        else "${(it / 1_048_576L).coerceAtLeast(1)} MB"
    }
    val match = when {
        failure != null -> "Failed  ·  $failure"
        file.match == Match.PACK -> "Saved season pack"
        file.match == Match.CHECKED -> "Verified match"
        else -> "Confirm edition"
    }
    val details = listOfNotNull(match,file.cloudKind.label,hints,file.language).joinToString("  ·  ")
    line.setPadding(dp(14),dp(10),dp(14),dp(10))
    val badge = label(if (file.resolution == null) "–" else resolution,14,background,true).apply {
        gravity = Gravity.CENTER
        background = shape(accent,7)
    }
    line.addView(badge,LinearLayout.LayoutParams(dp(70),dp(30)))
    val names = column()
    names.addView(label(title,16,text,true).apply {
        setSingleLine()
        ellipsize = TextUtils.TruncateAt.MIDDLE
    })
    names.addView(label(details,13,muted).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    },wrap().apply { topMargin=dp(4) })
    line.addView(names,LinearLayout.LayoutParams(0,WRAP_CONTENT,1f).apply {
        marginStart=dp(14)
        marginEnd=dp(12)
    })
    if (size!=null) line.addView(label(size,15,accent,true),wrap())
    return FrameLayout(line.context).apply {
        outlineClip(this,12)
        focusOutline(this,12)
        contentDescription = listOfNotNull(title,resolution,size,details).joinToString(", ")
        addView(line,FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,WRAP_CONTENT))
    }
}
