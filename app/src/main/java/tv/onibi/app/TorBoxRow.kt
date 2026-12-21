package tv.onibi.app

import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.util.Locale

internal fun StreamChoice.sourceSize(): String? = bytes?.takeIf { it>0 }?.let {
    if (it>=1_073_741_824L) String.format(Locale.US,"%.2f GB",it/1_073_741_824.0)
    else "${(it/1_048_576L).coerceAtLeast(1)} MB"
}

internal fun StreamChoice.sourceDetails(hints: String?,failure: String?,connected: Boolean): String {
    val route = when {
        pending -> "Unavailable"
        animePage!=null -> "Inspect anime"
        releasePage!=null -> "Inspect release"
        libraryFile!=null -> "In library"
        needsCloud && !connected -> "Needs TorBox"
        needsCloud -> "Cache required"
        playlist!=null -> "Playlist"
        saved?.service==SavedService.ALL -> "Confirm saved link"
        saved!=null -> "Saved file"
        document!=null -> "Local"
        else -> "Direct"
    }
    val status = when {
        failure!=null -> "Failed · $failure"
        match==Match.PACK -> "Saved season pack"
        match==Match.CHECKED -> if (seasonFiles) "Verified season pack" else "Verified"
        match==Match.PROVIDER -> "Provider match"
        else -> "Confirm edition"
    }
    return listOfNotNull(status,provider.cleanLabel(50).ifBlank { null },route,hints,language,
        fileIndex?.let { "File ${it+1}" }).joinToString("  ·  ")
}

/** Same two-line layout for TorBox and expanded results. Playback URLs never go into a row. */
internal fun TvStyle.sourceRow(file: StreamChoice,resolution: String,hints: String?,failure: String?,
                              connected: Boolean): FrameLayout {
    val line = row()
    val title = file.fileName.cleanLabel(240).ifBlank { file.label.cleanLabel(240) }.ifBlank { "Video" }
    val size = file.sourceSize()
    val details = file.sourceDetails(hints,failure,connected)
    line.setPadding(dp(14),dp(10),dp(14),dp(10))
    val format = when (val height = file.resolution) {
        null -> "–"
        2160 -> "4K"
        4320 -> "8K"
        else -> if (height in 1..9999) "${height}p" else resolution
    }
    val badge = label(format,14,background,true).apply {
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
        contentDescription = listOfNotNull(title,format,size,details).joinToString(", ")
        addView(line,FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,WRAP_CONTENT))
    }
}
