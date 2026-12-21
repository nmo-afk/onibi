package tv.onibi.app

/** The AniList entry has its own title, year and numbering. Never copy an AniList
 * sequel year onto a canonical TV record or derive a TV season from an anime ID. */
internal object AnimeSources {
    fun entry(t: PlaybackTitle): PlaybackTitle? {
        val id = t.anime?.takeIf { it>0 } ?: return null
        if (t.animeOnly) return t
        if (t.mapping.isNullOrBlank() || (t.absolute ?: 0) !in 1..10000) return null
        val name = t.animeName?.takeIf { it.isNotBlank() } ?: return null
        if (t.animeFilm!=null && t.animeFilm!=(!t.series)) return null
        if (!t.series && t.absolute!=1) return null
        return PlaybackTitle(name,t.subtitle,"",anime=id,animeName=name,animeAlias=t.animeAlias,
            releaseYear=t.animeYear,absolute=t.absolute.takeIf { t.series },animeOnly=true,
            malId=t.malId,kitsuId=t.kitsuId,released=t.released)
    }

    fun titles(t: PlaybackTitle) = listOfNotNull(Edition.name(t),t.animeName,t.animeAlias)
        .map(::searchText).filter { it.isNotBlank() }.distinct()

    fun related(names: List<String>,value: String): Boolean {
        val words=" "+searchText(value)+" "
        return names.any { " $it " in words }
    }

    fun autoplay(t: PlaybackTitle,enabled: Boolean,manual: Boolean): Boolean =
        enabled && !manual && t.released==true && (t.anime ?: 0)>0 &&
            (t.animeOnly || !t.mapping.isNullOrBlank()) &&
            (if (t.animeEpisode) (t.absolute ?: 0) in 1..10000 else (t.absolute==null && t.animeOnly) || t.absolute==1)

    // Only providers that do not invent TV coordinates can search a standalone entry.
    fun supports(source: Origin,t: PlaybackTitle): Boolean {
        if (!t.animeOnly) return true
        if ((t.anime ?: 0)<=0 || t.released==false) return false
        return when (source.kind) {
            SourceKind.SITE -> source.site?.supports(t)==true
            SourceKind.MANIFEST -> source.manifest?.rules?.supports(t)==true
            SourceKind.INDEX -> t.released==true && source.index?.format?.let {
                (it.animeOnly && it!=IndexFormat.NNMCLUB) ||
                    it==IndexFormat.RSS || it==IndexFormat.TORZNAB || it==IndexFormat.PROWLARR
            }==true
            SourceKind.CLOUD,SourceKind.FOLDERS,SourceKind.DEVICE,SourceKind.SAVED,SourceKind.EASYNEWS ->
                t.released==true
            else -> false
        }
    }

    /** Provider metadata can nominate one exact, explicitly named file. Untitled
     * torrent listings stay manual and a provider URL is never used to unlock one. */
    fun manifest(t: PlaybackTitle,choice: StreamChoice): StreamChoice? {
        if (choice.pending) return null
        val url = choice.url
        if (url!=null) {
            if (!url.startsWith("https://",true) || choice.torBoxStream) return null
            return choice.copy(magnet=null,match=AnimeEvidence.manifest(t,choice),animeFile=true,animeIdBound=true)
        }
        if (t.released!=true || choice.fileName.isBlank()) return null
        val hash = choice.magnet?.let(IndexResults::btih)?.takeUnless { it.all { c -> c=='0' } } ?: return null
        val evidence = AnimeEvidence.manifest(t,choice)
        if (evidence!=Match.CHECKED) return null
        return choice.copy(magnet="magnet:?xt=urn:btih:$hash",match=evidence,animeFile=true,animeIdBound=true)
    }

    // Recheck the actual cache response using the same AniList identity. An index
    // listing, a remembered pack, or an index position alone cannot choose the file.
    fun cached(pack: TorBoxItem,title: PlaybackTitle,hint: StreamChoice,automatic: Boolean): TorBoxFile? {
        val t = entry(title) ?: return null
        if (!hint.animeFile || hint.pending || hint.match.blocked || t.released!=true ||
            pack.kind!=CloudKind.TORRENT || (automatic && !hint.verified)) return null
        val named = hint.fileName.substringAfterLast('/').substringAfterLast('\\')
        if (hint.verified && (!hint.animeIdBound || named.isBlank() ||
            AnimeEvidence.match(t,named,hint.label,true)!=Match.CHECKED)) return null
        return pack.files.singleOrNull { file ->
            val leaf = file.name.substringAfterLast('/').substringAfterLast('\\')
            if (file.bytes<=0 || (named.isNotBlank() && !leaf.equals(named,true)) ||
                (hint.bytes!=null && hint.bytes!=file.bytes) ||
                (hint.fileIndex!=null && file.sourceIndex!=null && hint.fileIndex!=file.sourceIndex) ||
                TorBoxClient.chooseFile(listOf(file),null,null)==null) return@singleOrNull false
            if (hint.animeIdBound && named.isNotBlank())
                AnimeEvidence.match(t,leaf,pack.name,true)==Match.CHECKED
            else AnimeEvidence.library(t,pack.name,file)!=null
        }
    }
}
