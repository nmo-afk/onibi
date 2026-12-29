package tv.onibi.app

import java.net.URI

/** Applies to legacy presets, individual results from aggregators and redirect targets. */
internal object SourceSafety {
    private val retired = Regex("""(?i)(?<![a-z0-9])eztvx?(?![a-z0-9])""")
    private val unsafeFile = Regex("""(?i)\.(zip|rar|7z|exe|lnk|scr|bat|cmd|msi|vbs|ps1|hta|iso)(?=$|[\s?#&/)\]])""")

    fun blockedHost(host: String) = host.split('.').any { it.equals("eztv",true) || it.equals("eztvx",true) }
    fun blocked(vararg fields: String) = fields.any { retired.containsMatchIn(it) || unsafeFile.containsMatchIn(it) }

    fun blockedUrl(address: String): Boolean {
        val uri = runCatching { URI(address) }.getOrNull() ?: return false
        return blockedHost(uri.host.orEmpty()) || blocked(uri.path.orEmpty(),uri.query.orEmpty())
    }

    fun blocked(offer: StreamChoice) = blocked(offer.provider,offer.label,offer.fileName) ||
        offer.url?.let(::blockedUrl)==true || offer.magnet?.let(::blockedMagnet)==true

    fun blockedMagnet(value: String) = value.startsWith("magnet:",true) &&
        blocked(runCatching { URI(value).schemeSpecificPart }.getOrNull() ?: value)
}
