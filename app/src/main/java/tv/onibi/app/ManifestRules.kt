package tv.onibi.app

import org.json.JSONArray
import org.json.JSONObject

internal data class ManifestRoute(val type: String,val id: String)

/** A short resource name inherits the manifest's restrictions. Object resources stand alone. */
internal class ManifestRules private constructor(private val streams: List<Rule>) {
    private class Rule(val types: List<String>, val prefixes: List<String>?) {
        fun accepts(type: String,id: String) = type in types && (prefixes==null || prefixes.any { id.startsWith(it) })
        fun encode() = JSONObject().put("name","stream").put("types",JSONArray(types))
            .also { if (prefixes!=null) it.put("idPrefixes",JSONArray(prefixes)) }
    }

    fun supports(t: PlaybackTitle) = route(t)!=null
    fun route(t: PlaybackTitle): ManifestRoute? {
        // Maintain the existing IMDb route whenever a provider accepts it. No fallback fan-out.
        if (!t.animeOnly && streams.any { it.accepts(t.providerType,t.lookupId) }) return ManifestRoute(t.providerType,t.lookupId)
        val anime = t.anime?.takeIf { it>0 && (t.mapping!=null || t.animeOnly) } ?: return null
        val suffix = if (!t.animeEpisode) "" else ":"+(t.absolute?.takeIf { it in 1..10000 } ?: return null)
        val ids = listOf("anilist" to anime,"mal" to t.malId,"kitsu" to t.kitsuId)
        for (type in listOf(t.providerType,"anime")) for ((namespace,number) in ids) {
            if (number==null || number<=0) continue
            val id = "$namespace:$number$suffix"
            if (streams.any { rule -> rule.prefixes?.any { it==namespace || it=="$namespace:" }==true &&
                    rule.accepts(type,id) }) return ManifestRoute(type,id)
        }
        return null
    }
    fun encode() = JSONArray(streams.map { it.encode() })
    fun description(): String {
        val types = listOf("movie","series").filter { type ->
            streams.any { it.accepts(type,"tt1234567") || it.accepts(type,"tt1234567:1:1") }
        }
        val anime = streams.flatMap { it.prefixes.orEmpty() }.map { it.removeSuffix(":") }
            .filter { it in listOf("anilist","mal","kitsu") }.distinct()
        val normal = when {
            types.size==2 -> "Movies and series"
            types.singleOrNull()=="movie" -> "Movies only"
            types.singleOrNull()=="series" -> "Series only"
            else -> "Restricted identifiers"
        }
        return if (anime.isEmpty()) normal else normal+"   ·   Anime IDs   "+anime.joinToString(", ")

    }

    companion object {
        fun address(text: String): String {
            val entered = text.trim()
            val https = if (entered.startsWith("stremio://",true)) "https://"+entered.substringAfter("://") else entered
            val u = OnibiHttp.parseUrl(https)
            // URI.normalize() can leave a leading /../ intact. Check decoded segments too.
            if (u.scheme!="https" || u.host.trimEnd('.').equals("api.torbox.app",true) ||
                !u.rawPath.endsWith("/manifest.json") || u.normalize()!=u ||
                u.path.split('/','\\').any { it=="." || it==".." })
                throw ServiceError("Use an HTTPS or Stremio install link ending in /manifest.json.")
            return u.toString()
        }

        private fun strings(obj: JSONObject, key: String): List<String>? {
            if (!obj.has(key)) return null
            val a = obj.optJSONArray(key) ?: throw ServiceError("The provider’s stream rules are invalid.")
            if (a.length()>128) throw ServiceError("Too many stream rules.")
            return (0 until a.length()).map { i ->
                (a.opt(i) as? String)?.takeIf { it.length in 1..100 && it.none(Char::isISOControl) }
                    ?: throw ServiceError("The provider’s stream rules are invalid.")
            }.distinct()
        }

        fun read(manifest: JSONObject): ManifestRules {
            if (manifest.optJSONObject("behaviorHints")?.optBoolean("configurationRequired")==true)
                throw ServiceError("Configure the provider first, then use its personal install link.")
            val resources = manifest.optJSONArray("resources") ?: throw ServiceError("No provider resources were listed.")
            if (resources.length()>128) throw ServiceError("Too many manifest resources.")
            val streams = (0 until resources.length()).mapNotNull { i ->
                val resource = resources.opt(i)
                val owner = when {
                    resource=="stream" -> manifest
                    resource is JSONObject && resource.optString("name")=="stream" -> resource
                    else -> return@mapNotNull null
                }
                val types = strings(owner,"types") ?: throw ServiceError("Missing stream types. Check the provider’s install link.")
                Rule(types.filter { it=="movie" || it=="series" || it=="anime" },strings(owner,"idPrefixes"))
            }
            if (streams.isEmpty()) throw ServiceError("No stream interface was advertised.")
            return ManifestRules(streams)
        }

        fun restore(resources: JSONArray) = read(JSONObject().put("resources",resources))
    }
}

internal enum class VideoCategory(val label: String) {
    MOVIES("Movies"), TV("TV episodes"), ANIME("Anime");

    companion object {
        fun of(t: PlaybackTitle) = when {
            t.anime!=null -> ANIME
            t.series -> TV
            else -> MOVIES
        }
    }
}
