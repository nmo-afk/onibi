package tv.onibi.app

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle

internal class SourceProvidersActivity : ServiceScreen() {
    private val registry by lazy { SourceRegistry(applicationContext) }
    private val indexes by lazy { IndexProfiles(applicationContext) }
    private val storage by lazy { SourceProviders(this) }
    private var selected: String? = null
    private var detail = false
    private var form = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        listProviders()
    }
    override fun onRestart() {
        super.onRestart()
        selected?.let { edit(it) } ?: listProviders()
    }
    private fun listProviders(restore: String?=null) {
        selected = null
        detail = false
        form = false
        val providers = registry.entries()
        val on = providers.count { it.enabled }
        val setup = providers.count { it.enabled && it.state==DiscoveryState.SETUP }
        screen("Sources and libraries","$on of ${providers.size} switched on   ·   $setup need setup. Searches send the title or ID and episode to enabled services.",restore) {
            action("Enable all sources and categories","all") {
                registry.enableAll()
                listProviders("all")
                message("All sources are on. Accounts, permissions and TorBox lookup limits stay unchanged.")
            }
            if (providers.any { p -> p.enabled && (p.site!=null || p.index?.let { !it.custom && it.address.isNotBlank() }==true) })
                action("Pause public indexes and anime sites","pause_indexes") {
                    registry.pausePublicIndexes()
                    listProviders("all")
                    message("Public presets paused. Your connected libraries, manifests and custom servers are unchanged.")
                }
            if (providers.isNotEmpty()) action("Jump to a source","jump") {
                val sorted = providers.sortedBy { it.name.lowercase() }
                AlertDialog.Builder(this@SourceProvidersActivity).setTitle("Sources A–Z")
                    .setItems(sorted.map { it.name }.toTypedArray()) { _,i -> edit(sorted[i].key) }
                    .setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
            }
            action("Add a compatible stream manifest","add") { add() }
            action("Set up an index server or feed","index") { chooseIndex() }
            val ids = AnimeIdentifiers(applicationContext)
            action("Anime provider IDs   ·   "+if (ids.installed) "List installed" else "Optional download","ids") {
                identifierSettings(ids)
            }
            note("Built-in indexes search for torrent metadata. Playing these results needs a matching cached file in TorBox. Last search shows the last response from each source.")
            for ((i,p) in providers.withIndex()) {
                val status = when {
                    !p.enabled -> "Off"
                    p.state==DiscoveryState.SETUP -> "On · Setup needed"
                    p.kind==SourceKind.SITE -> "On · Anime pages"
                    p.kind==SourceKind.INDEX && p.state==DiscoveryState.READY -> "On · Index"
                    else -> "On · ${p.state.label}"
                }
                val previous = registry.status(p.key)?.takeIf { p.enabled && p.state==DiscoveryState.READY }
                action("${i+1}.  ${p.name}   ·   $status"+previous?.let { "   ·   Last search   $it" }.orEmpty(),p.key) { edit(p.key) }
            }
            action("Playback limits and autoplay") { startActivity(Intent(this@SourceProvidersActivity,SettingsActivity::class.java)) }
            note("TMDb, Trakt and AniList supply titles and progress. Playback requires a connected video source. No stream is opened during setup.")
            action("Done") { finish() }
        }
    }
    private fun edit(key: String) {
        val list = registry.entries()
        val index = list.indexOfFirst { it.key==key }
        val p = list.getOrNull(index) ?: return listProviders()
        selected = key
        detail = true
        form = false
        fun launch(target: Class<*>) = startActivity(Intent(this,target))
        screen(p.name,"Priority ${index+1} of ${list.size}   ·   ${p.state.label}") {
            when(p.kind) {
                SourceKind.SITE -> {
                    note("Searches mapped AniList titles on "+requireNotNull(p.site).base+".")
                    note("Choose a series to inspect the episode list. Plain media sources can open in Onibi. Interactive players require a separate browser. Website viewing does not update watch progress.")
                }
                SourceKind.EASYNEWS -> {
                    note("One video search per title on your Easynews membership. Direct playback uses your Easynews data allowance. It does not use TorBox.")
                    action(if (p.state==DiscoveryState.SETUP) "Set up Easynews" else "Change Easynews account") { easynewsForm() }
                    if (p.state!=DiscoveryState.SETUP) action("Forget Easynews on this device") {
                        AlertDialog.Builder(this@SourceProvidersActivity).setTitle("Remove saved Easynews login?")
                            .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                            .setPositiveButton("Remove") { _,_ ->
                                load("Removing login…",{ Easynews.forget(applicationContext) }) {
                                    registry.clearStatus(key)
                                    edit(key)
                                }
                            }.show()
                    }
                }
                SourceKind.SAVED -> {
                    val service = requireNotNull(p.saved)
                    note(service.help)
                    note("Only this provider receives its token. Title matching runs on this device. No transfer is created.")
                    action(if (p.state==DiscoveryState.SETUP) "Enter API token" else "Replace API token") { savedForm(service) }
                    if (p.state!=DiscoveryState.SETUP) action("Forget on this device") {
                        AlertDialog.Builder(this@SourceProvidersActivity).setTitle("Remove ${service.label} from Onibi?")
                            .setMessage("This removes the local token. Your saved files remain on the service.")
                            .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                            .setPositiveButton("Remove") { _,_ ->
                                load("Removing token…",{ service.forget(applicationContext) }) {
                                    registry.clearStatus(service.key)
                                    edit(service.key)
                                }
                            }.show()
                    }
                }
                SourceKind.INDEX -> {
                    val profile = requireNotNull(p.index)
                    val type = profile.format
                    note(type.help)
                    if (p.state==DiscoveryState.ACCESS) note("Saved index settings are unreadable. Check device storage before changing them.")
                    else {
                        if (profile.address.isNotBlank()) note("Search host   ·   ${profile.authority}")
                        action(if (profile.address.isBlank()) "Set up server" else "Use a different server") { indexForm(profile,false) }
                        if (profile.address.isNotBlank()) action("Add another ${type.label} server") { indexForm(profile,true) }
                        if (profile.custom) {
                            val restoreDefault = profile.id==type.key && type.root.isNotEmpty()
                            val text = if (restoreDefault) "Restore built-in server" else "Remove saved server"
                            action(text) {
                                AlertDialog.Builder(this@SourceProvidersActivity).setTitle("$text?")
                                    .setMessage(if (restoreDefault) "Future searches will use ${type.root}." else "Delete the saved address and any key on this device.")
                                    .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                                    .setPositiveButton("Continue") { _,_ ->
                                        load("Updating saved sources…",{ indexes.save(key,null) }) {
                                            registry.clearStatus(key)
                                            listProviders(key)
                                        }
                                    }.show()
                            }
                        }
                    }
                    note("Only release metadata is requested during a title search. A matching cached file is required for playback.")
                }
                SourceKind.CLOUD -> {
                    note("Onibi checks your TorBox torrents first. In source selection, choose Run Scrapers to search other providers. Autoplay searches them only if no playable file matches.")
                    note("Reuse the file list for ten minutes. With automatic reads off, only a saved list or a manual check can supply library matches. Searching saved Usenet and web downloads stays manual.")
                    action(if (p.state==DiscoveryState.SETUP) "Connect TorBox" else "Open TorBox account and library") { launch(TorBoxActivity::class.java) }
                    val auto = registry.includeCloud
                    action("Read library on Play or Choose source   ·   "+if (auto) "On" else "Off","auto") {
                        if (auto) { registry.autoCloud(false); edit(key) }
                        else AlertDialog.Builder(this@SourceProvidersActivity).setTitle("Check TorBox first on Play or Choose source?")
                            .setMessage("Allow one file list lookup if the saved list has expired. No stream warming, link previews or scheduled refresh.")
                            .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                            .setPositiveButton("Allow") { _,_ -> registry.autoCloud(true); edit(key) }.show()
                    }
                }
                SourceKind.CATALOGUE -> {
                    note("Connect your Xtream account, then save the movie or series catalogue. Onibi checks the selected episode against the series before starting playback.")
                    action("Xtream account and channels") { launch(XtreamActivity::class.java) }
                    if (xtream()!=null) action("Save or browse movies and series") { launch(VideoLibrary::class.java) }
                }
                SourceKind.JELLYFIN -> {
                    note("Find exact IMDb or TMDb matches in your Jellyfin library. Direct files require compatible codecs and a trusted HTTPS server.")
                    if (p.state==DiscoveryState.SETUP) action("Sign in to my Jellyfin server") { jelly() }
                    else action("Forget Jellyfin on this device") {
                        load("Removing the saved session…",{ JellySession.forget(applicationContext) }) { edit(key) }
                    }
                }
                SourceKind.PLAYLIST -> {
                    note("Only choose groups containing on-demand videos. Live TV and guide listings stay in Live TV. Playlist results require confirmation.")
                    val profile = PlaylistVideos.current(applicationContext)
                    if (profile!=null) action("Choose on-demand groups") { chooseGroups(profile) }
                    action("Manage M3U playlist") { launch(LivePlaylistActivity::class.java) }
                }
                SourceKind.FOLDERS -> {
                    note("Grant folder access, then select Scan for title searches. Only that folder and its subfolders are included. Scans stay in memory until Onibi closes.")
                    action("Choose or scan folders") { launch(LocalFilesActivity::class.java) }
                }
                SourceKind.DEVICE -> {
                    note("Choose Browse videos indexed by this device to grant read access. The device index is included once permission is granted.")
                    action("Files and permissions") { launch(LocalFilesActivity::class.java) }
                }
                SourceKind.MANIFEST -> {
                    note("A compatible provider receives an IMDb ID or a supported anime ID and episode number when you select a title. Disable it here to stop future searches.")
                    note(p.manifest?.rules?.description() ?: "Saved with an earlier version. Refresh to read supported titles.")
                    action("Refresh provider details") {
                        load("Reading the manifest…",{ storage.refresh(key) }) { edit(key) }
                    }
                    action("Remove provider") {
                        AlertDialog.Builder(this@SourceProvidersActivity).setTitle("Remove this manifest?")
                            .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null).setPositiveButton("Remove") { _,_ ->
                                load("Saving…",{ storage.save(storage.read().filterNot { it.id==p.key }) }) { listProviders() }
                            }.show()
                    }
                }
            }
            action(if (p.enabled) "Disable in title searches" else "Enable in title searches","enabled") {
                load("Saving…",{ registry.change(p,!p.enabled) }) { edit(key) }
            }
            if (p.kind==SourceKind.CATALOGUE || p.kind==SourceKind.JELLYFIN) {
                val tvdb = registry.useTvdb(key)
                action("Anime episode order   ·   "+if (tvdb) "TVDB" else "TMDb","order") {
                    registry.useTvdb(key,!tvdb)
                    edit(key)
                }
                note("Match the order used on your server. TVDB skips anime without verified TVDB numbers. The AniList episode stays the same.")
            }
            if (p.enabled) for (category in VideoCategory.values()) {
                if (p.index?.format?.accepts(category)==false || p.site!=null && category!=VideoCategory.ANIME) continue
                val on = registry.includes(key,category)
                action("${category.label}   ·   "+if (on) "Included" else "Excluded","category/${category.name}") {
                    registry.include(key,category,!on)
                    edit(key)
                }
            }
            if (index>1) action("Move to first") { registry.move(key,-index); edit(key) }
            if (index>0) action("Move up") { registry.move(key,-1); edit(key) }
            if (index<list.lastIndex) action("Move down") { registry.move(key,1); edit(key) }
            action("Back to sources") { listProviders(key) }
        }
    }
    private fun identifierSettings(ids: AnimeIdentifiers) {
        detail=true
        screen("Anime provider IDs","Onibi uses AniList and MyAnimeList IDs supplied by the selected show. This optional list fills in missing MyAnimeList and Kitsu IDs for compatible manifests.") {
            note("Download the public Fribb anime ID list from GitHub. The request contains no title, viewing history or account details. Existing episode mappings stay in place.")
            action(if (ids.installed) "Refresh ID list" else "Download ID list") {
                load("Updating the anime ID list…",{ ids.update() }) { count ->
                    identifierSettings(ids)
                    message("Saved IDs for $count AniList entries.")
                }
            }
            if (ids.installed) action("Remove downloaded IDs") {
                load("Removing local copy…",{ ids.forget() }) { identifierSettings(ids) }
            }
            action("Back to sources") { listProviders("ids") }
        }
    }

    private fun easynewsForm() {
        form = true
        screen("Easynews","Use your Easynews member login. Onibi saves it in encrypted storage and sends it only to members.easynews.com over HTTPS when you search or play a file.") {
            val name = field("Username").apply { isSaveEnabled=false }
            val password = field("Password",privateValue=true)
            action("Save and enable") {
                val user = name.text.toString()
                val secret = password.text.toString()
                password.text.clear()
                load("Saving account…",{
                    Easynews.save(applicationContext,user,secret)
                    registry.enable(Easynews.KEY)
                    registry.clearStatus(Easynews.KEY)
                }) { edit(Easynews.KEY) }
            }
            action("Back") { edit(Easynews.KEY) }
        }
    }

    private fun savedForm(service: SavedService) {
        form = true
        screen(service.label,"Enter an API token for ${service.host}. Saving uses encrypted storage. The first title search will read the file list.") {
            val token = field("API token",privateValue=true)
            action("Save and enable") {
                val input = token.text.toString()
                token.text.clear()
                load("Saving account…",{
                    service.connect(applicationContext,input)
                    registry.enable(service.key)
                    registry.clearStatus(service.key)
                }) { edit(service.key) }
            }
            action("Back") { edit(service.key) }
        }
    }

    private fun chooseIndex() {
        val sources = registry.entries().filter { it.kind==SourceKind.INDEX && it.index?.format?.root=="" &&
            it.index?.format?.key==it.key }
        AlertDialog.Builder(this).setTitle("Choose a search interface")
            .setItems(sources.map { it.name }.toTypedArray()) { _,which -> edit(sources[which].key) }
            .setOnKeyListener(RemoteGuard()).setNegativeButton("Back",null).show()
    }

    private fun indexForm(profile: IndexProfile, another: Boolean) {
        form = true
        val type = profile.format
        screen(type.label,type.help) {
            val name = field("Display name",if (another) "" else profile.label)
            val address = field(if (type==IndexFormat.RSS) "RSS query template" else "HTTPS server address",privateValue=true)
            val key = if (type.usesKey) field(if (type==IndexFormat.PROWLARR) "API key" else "API key if required",privateValue=true) else null
            note("Only the host appears in confirmation. Saving does not make a network request.")
            action("Save and enable") {
                val candidate = try {
                    indexes.prepare(profile,another,name.text.toString(),address.text.toString(),key?.text?.toString().orEmpty())
                } catch (error: ServiceError) {
                    message(error.message.orEmpty())
                    return@action
                }
                AlertDialog.Builder(this@SourceProvidersActivity).setTitle("Use this search server?")
                    .setMessage(candidate.authority+" will receive title searches and any key you supplied for this server.")
                    .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                    .setPositiveButton("Save") { _,_ ->
                        address.text.clear()
                        key?.text?.clear()
                        load("Saving index…",{
                            indexes.save(candidate.id,candidate)
                            registry.enable(candidate.id)
                            registry.clearStatus(candidate.id)
                        }) { edit(candidate.id) }
                    }.show()
            }
            action("Back") { edit(profile.id) }
        }
    }

    private fun chooseGroups(profile: PlaylistVideos) {
        load("Reading saved groups…",{ profile.groups() }) { groups ->
            if (groups.isEmpty()) return@load message("Import a playlist with named groups first.")
            val chosen = BooleanArray(groups.size) { profile.included(groups[it]) }
            AlertDialog.Builder(this).setTitle("Include up to 12 on-demand groups")
                .setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                .setMultiChoiceItems(groups.toTypedArray(),chosen) { _,i,checked -> chosen[i]=checked }
                .setPositiveButton("Save") { _,_ ->
                    val picked = groups.filterIndexed { i,_ -> chosen[i] }
                    if (picked.size>12) message("Choose 12 groups or fewer.")
                    else load("Saving groups…",{ profile.save(picked) }) { edit(SourceRegistry.PLAYLIST) }
                }.show()
        }
    }

    private fun jelly() {
        form = true
        screen("Jellyfin","Use your own server's HTTPS base address, including its base path if needed. Only the session is saved. Remove the device from Jellyfin to revoke it on the server.") {
            val address = field("Server address",url=true).apply { isSaveEnabled=false }
            val name = field("Username").apply { isSaveEnabled=false }
            val password = field("Password",privateValue=true)
            action("Connect library") {
                val host = address.text.toString()
                val user = name.text.toString()
                val pass = password.text.toString()
                password.text.clear()
                val verified = runCatching { JellySession.baseAddress(host) }.getOrNull()
                if (verified==null) message("Enter a valid HTTPS server address.")
                else AlertDialog.Builder(this@SourceProvidersActivity).setTitle("Sign in to this server?")
                    .setMessage(verified).setOnKeyListener(RemoteGuard()).setNegativeButton("Cancel",null)
                    .setPositiveButton("Connect") { _,_ ->
                        load("Signing in…",{ JellySession.login(applicationContext,verified,user,pass) }) { edit(SourceRegistry.JELLY) }
                    }.show()
            }
            action("Back") { edit(SourceRegistry.JELLY) }
        }
    }
    private fun add() {
        detail = true
        screen("Add a stream manifest","Use an authorised Stremio-compatible install link from a service such as MediaFusion or AIOStreams. Save up to 24 manifests. The HTTPS or stremio:// address should end in /manifest.json. Do not enter an account password or a video link.") {
            val address = field("Provider install link",privateValue=true)
            action("Verify and add") {
                val url = address.text.toString()
                load("Checking the advertised stream interface…",{ storage.add(url) }) { listProviders(it.id) }
            }
            action("Back to sources") { listProviders() }
        }
    }
    @Deprecated("Fire TV Back")
    override fun onBackPressed() {
        cancelRequest()
        when {
            form -> selected?.let { edit(it) } ?: listProviders()
            detail -> listProviders(selected)
            else -> finish()
        }
    }
}
