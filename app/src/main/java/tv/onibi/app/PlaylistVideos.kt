package tv.onibi.app

import android.content.Context

/** Keep the stream address in the existing encrypted playlist until the viewer selects the item. */
internal class PlaylistMatch(val revision: String,val group: String,val id: String)

internal class PlaylistVideos(private val app: Context,private val profile: M3uProfile) {
    private val prefs = app.getSharedPreferences("on_demand_groups",Context.MODE_PRIVATE)
    private fun selected(): Set<String> = if (prefs.getString("owner",null)==profile.scope)
        prefs.getStringSet("groups",emptySet()).orEmpty() else emptySet()
    val ready get() = selected().isNotEmpty()
    fun groups(): List<String> = GuideStore(app,profile.scope).use { db ->
        db.readableDatabase.rawQuery("SELECT DISTINCT category FROM stations WHERE owner=? ORDER BY category COLLATE NOCASE",
            arrayOf(profile.scope)).use { cursor -> buildList {
            while (cursor.moveToNext()) add(cursor.getString(0))
        } }
    }
    fun included(group: String) = opaque(group) in selected()
    fun save(groups: List<String>) {
        require(groups.size<=12)
        if (M3uProfile.current(app)?.revision!=profile.revision) throw ServiceError("Open your current playlist again.")
        prefs.edit().putString("owner",profile.scope).putStringSet("groups",groups.map(::opaque).toSet()).apply()
    }

    fun lookup(t: PlaybackTitle): SourceResult {
        val allowed = selected()
        if (allowed.isEmpty()) return SourceResult(DiscoveryState.SETUP)
        val matches = mutableListOf<StreamChoice>()
        val query = searchText(Edition.name(t))
        if (query.isEmpty()) return SourceResult(DiscoveryState.EMPTY)
        val names = groups().filter { opaque(it) in allowed }
        if (names.isEmpty()) return SourceResult(DiscoveryState.STALE)
        GuideStore(app,profile.scope).use { db ->
            for (group in names) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                db.readableDatabase.rawQuery("SELECT id,name FROM stations WHERE owner=? AND category=? ORDER BY rowid",
                    arrayOf(profile.scope,group)).use { cursor ->
                    while (cursor.moveToNext() && matches.size<40) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val id = cursor.getString(0)
                        val label = cursor.getString(1)
                        val tokens = " "+searchText(label)+" "
                        if (" $query " !in tokens && " ${t.imdbId} " !in tokens) continue
                        if (FileEvidence.match(t,"",TorBoxFile(0,label,0))==null) continue
                        // An M3U label cannot by itself prove the identity of the linked file.
                        matches += StreamChoice("M3U · $group",label,StreamSources.pixels(label),null,null,
                            SourceRegistry.PLAYLIST,match=Match.UNKNOWN,playlist=PlaylistMatch(profile.revision,group,id))
                    }
                }
                if (matches.size>=40) break
            }
        }
        if (profile.revision!=M3uProfile.current(app)?.revision) return SourceResult(DiscoveryState.STALE)
        return SourceResult(DiscoveryState.EMPTY,matches)
    }

    fun resolve(t: PlaybackTitle,s: StreamChoice): String? {
        val slot = s.playlist ?: return null
        if (slot.revision!=profile.revision || !included(slot.group)) return null
        val uri = profile.resolve(app,slot.id)?.let { OnibiHttp.parseUrl(it) } ?: return null
        if (profile.revision!=M3uProfile.current(app)?.revision) return null
        if (uri.scheme!="https" || uri.host.trimEnd('.').equals("api.torbox.app",true))
            throw ServiceError("Choose a direct HTTPS video from your playlist.")
        val file = uri.path.orEmpty().substringAfterLast('/')
        if (file.substringAfterLast('.').lowercase() !in setOf("mp4","mkv","m4v","mov","webm","avi","m3u8"))
            throw ServiceError("Choose an on-demand video file or HLS playlist. Live channels open in Live TV.")
        val direct = Edition.evaluate(t,file,strict=true)
        val canonical = Edition.evaluate(t.copy(lookupSeason=null,lookupEpisode=null),file,strict=true)
        if ((direct.blocked && canonical.blocked) || FileEvidence.multiple(file))
            throw ServiceError("The file address conflicts with this episode or edition.")
        return uri.toString()
    }

    companion object {
        fun current(c: Context) = M3uProfile.current(c)?.let { PlaylistVideos(c.applicationContext,it) }
        fun forget(c: Context,scope: String) {
            val prefs = c.getSharedPreferences("on_demand_groups",Context.MODE_PRIVATE)
            if (prefs.getString("owner",null)==scope) prefs.edit().clear().apply()
        }
    }
}
