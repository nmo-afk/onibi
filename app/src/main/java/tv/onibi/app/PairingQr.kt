package tv.onibi.app

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/** Only the provider's public activation page goes into the symbol. */
internal object PairingQr {
    fun page(link: String): String? {
        val uri = runCatching { OnibiHttp.parseUrl(link) }.getOrNull() ?: return null
        if (link.matches(Regex("""https://anilist\.co/api/v2/oauth/authorize\?client_id=[1-9][0-9]{0,9}&response_type=token""")))
            return link
        if (uri.scheme != "https" || uri.port !in listOf(-1, 443) ||
            uri.rawQuery != null || uri.rawPath.length > 100 || uri.rawPath != uri.normalize().rawPath
        ) return null
        val host = uri.host.lowercase()
        val paths = when (host) {
            "trakt.tv", "www.trakt.tv", "auth.trakt.tv", "app.trakt.tv" -> setOf("/activate", "/auth/activate")
            "torbox.app", "www.torbox.app" -> setOf("/oauth/device", "/device", "/activate")
            else -> return null
        }
        return link.takeIf { uri.rawPath.trimEnd('/') in paths }
    }

    fun symbol(link: String, size: Int) = page(link)?.let {
        QRCodeWriter().encode(it, BarcodeFormat.QR_CODE, size, size)
    }

    fun bitmap(link: String, size: Int): Bitmap? {
        val matrix = symbol(link, size) ?: return null
        val pixels = IntArray(size * size) { i ->
            if (matrix[i % size, i / size]) Color.BLACK else Color.WHITE
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.RGB_565)
    }
}
