package tv.onibi.app

/** Provider IDs and artwork paths come from TMDb's watch-provider directory.
 * Network IDs belong to a different namespace, even when the names match. */
internal data class Brand(val name: String,val provider: Int,val network: Int?,val region: String,val icon: String,
                          val otherIds: List<Int> = emptyList()) {
    val providerIds get()=(listOf(provider)+otherIds).distinct()

    val image get()=icon.takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w154$it" }
    fun tile(asNetwork: Boolean)=MediaItem(if (asNetwork) "network/$name"
        else "provider/$region/${providerIds.joinToString("|")}",name,
        if (asNetwork) "Network" else "Streaming service",
        if (asNetwork) "Browse shows from $name" else "Available on $name · $region · Data from JustWatch",
        ItemKind.CATEGORY,logoUrl=image)
}

internal object CatalogueBrands {
    private val featured=listOf(
        Brand("Netflix",8,213,"US","/t2yyOv40HZeVlLjYsCsPHnWLk4W.jpg",listOf(1796)),
        Brand("Prime Video",9,1024,"US","/emthp39XA2YScoYL1p0sdbAH2WA.jpg",listOf(2100)),
        Brand("Disney+",337,2739,"US","/7rwgEs15tFwyR9NPQ5vpzxTj19Q.jpg"),
        Brand("Apple TV+",350,2552,"US","/6uhKBfmtzFqOcLousHwZuzcrScK.jpg"),
        Brand("Paramount+",2303,4330,"US","/xbhHHa1YgtpwhC8lb1NQ3ACVcLd.jpg",listOf(2616,531)),
        Brand("HBO Max",1899,3186,"US","/jbe4gVSfRlbPTdESXhEKpornsfu.jpg",listOf(384)),
        Brand("Peacock",387,3353,"US","/xTHltMrZPAJFLQ6qyCBjAnXSmZt.jpg",listOf(386)),
        Brand("Hulu",15,453,"US","/zxrVdFjIjLqkfnwyghnfywTn3Lh.jpg"),
        Brand("BBC iPlayer",38,null,"GB","/zY5SmHyAy1CoA3AfQpf58QnShnw.jpg"),
        Brand("ITVX",41,null,"GB","/clC87JljoZKeAHIwdlxd1AUn6cn.jpg",listOf(2300)),
        Brand("Channel 4",103,26,"GB","/kJ9GcmYk5zJ9nJtVX8XjDo9geIM.jpg",listOf(2311)),
        Brand("NOW",39,null,"GB","/cQQYtdaCg7vDo28JPru4v8Ypi8x.jpg",listOf(591)),
        Brand("Sky Go",29,null,"GB","/fBHHXKC34ffxAsQvDe0ZJbvmTEQ.jpg"),
        Brand("BritBox",151,null,"US","/aGIS8maihUm60A3moKYD9gfYHYT.jpg"),
        Brand("Crunchyroll",283,null,"US","/8Gt1iClBlzTeQs8WQm8UrCoIxnQ.jpg"),
        Brand("AMC+",526,null,"US","/xlonQMSmhtA2HHwK3JKF9ghx7M8.jpg"),
        Brand("Starz",43,318,"US","/eWp5LdR4p4uKL0wACBBXapDV2lB.jpg"),
        Brand("Tubi",73,null,"US","/w2TDH9TRI7pltf5LjN3vXzs7QbN.jpg"),
        Brand("Pluto TV",300,null,"US","/t6N57S17sdXRXmZDAkaGP0NHNG0.jpg"),
        Brand("Discovery+",520,null,"US","/wYRiUqIgWcfUvO6OPcXuUNd4tc2.jpg"),
    )
    private val broadcast=listOf(
        Brand("ABC",148,2,"US","/l9BRdAgQ3MkooOalsuu3yFQv2XP.jpg"),
        Brand("NBC",79,6,"US","/wSAxtofaArEuTOsqBmghVuJx7eP.jpg"),
        Brand("CBS",78,16,"US","/2BPU00vSfCZ4XI2CnQCBv8rZk2f.jpg"),
        Brand("FOX",328,19,"US","/rbCRT408gY44bZH0KdtmKzoituI.jpg"),
        Brand("HBO",118,49,"US","/fWqVPYArdFwBc6vYqoyQB6XUl85.jpg"),
        Brand("AMC",80,174,"US","/dTKs9JkJl06hnbnqUXHAxUwZrUS.jpg"),
        Brand("The CW",83,71,"US","/6Y6w3F5mYoRHCcNAG0ZD2AndLJ2.jpg"),
        Brand("FX",123,88,"US","/twV9iQPYeaoBzwsfRFGMGoMIUg8.jpg"),
        Brand("PBS",209,14,"US","/bbxgdl6B5T75wJE713BiTCIBXyS.jpg"),
        Brand("BBC One",38,4,"GB","/zY5SmHyAy1CoA3AfQpf58QnShnw.jpg"),
        Brand("BBC Two",38,332,"GB","/zY5SmHyAy1CoA3AfQpf58QnShnw.jpg"),
        Brand("ITV1",41,9,"GB","/clC87JljoZKeAHIwdlxd1AUn6cn.jpg"),
        Brand("Sky Atlantic",29,1063,"GB","/fBHHXKC34ffxAsQvDe0ZJbvmTEQ.jpg"),
        Brand("Showtime",37,67,"US","/4kL33LoKd99YFIaSOoOPMQOSw1A.jpg"),
        Brand("History",155,65,"US","/m6pLJ0l6MQJiKg1yxEs1holRSiq.jpg"),
        Brand("Freeform",211,1267,"US","/rgpmwMkXqFYch9cway9qWMw0uXu.jpg"),
        Brand("Syfy",215,77,"US","/f7iqKjWYdVoYVIvKP3nboULcrM2.jpg"),
        Brand("USA Network",322,30,"US","/ldU2RCgdvkcSEBWWbttCpVO450z.jpg"),
        Brand("TNT",363,41,"US","/gJnQ40Z6T7HyY6fbmmI6qKE0zmK.jpg"),
        Brand("Bravo",365,74,"US","/cezAIHmsUVvgAahfCR7J0z30y1N.jpg"),
        Brand("Food Network",366,143,"US","/auXCWejtQmZL7DplgokLXYq73Ed.jpg"),
        Brand("BBC America",397,493,"US","/ukSXbR5qFjO2qCHpc6ZhcGPSjTJ.jpg"),
        Brand("Paramount Network",418,2076,"US","/hG3NOo8CJJTq7CQMj44kLFHoWOi.jpg")
    )
    val pinnedNetworks=(broadcast+featured).filter { it.network!=null }
    private val entries=featured+broadcast
    private fun key(s: String)=searchText(s.replace("+"," plus "))
    private val aliases=mapOf("amazon prime video" to "prime video","amazon" to "prime video","disney" to "disney plus",
        "itv" to "itv1","bbc 1" to "bbc one","bbc 2" to "bbc two","apple tv" to "apple tv plus",
        "max" to "hbo max","cw" to "the cw","peacock premium" to "peacock")
    private val byName=entries.associateBy { key(it.name) }
    fun find(name: String)=key(name).let { byName[aliases[it] ?: it] }
    fun logo(item: MediaItem): Artwork {
        val directory=Artwork.address(item.logoUrl)
        if (!item.id.startsWith("network/")) return Artwork(directory,null)
        // Use a broadcaster's own mark ahead of its streaming platform, e.g. BBC One and iPlayer.
        val country=find(item.title)?.region?.lowercase().orEmpty()
        val known=ChannelBrand.lookup(XtreamChannel("network",item.title,null,groupId=country))
            ?.let(java.net.URI::create)
        return Artwork(known ?: directory,directory)
    }
    // A service can have several subscription plans. Keep the regional ID with the
    // tile so two identically named providers never resolve to each other by name.
    fun provider(tile: MediaItem): Brand? {
        val fields=tile.id.split('/')
        if (fields.size!=3 || fields.first()!="provider") return find(tile.title)
        val region=fields[1].takeIf { it=="US" || it=="GB" } ?: return null
        val ids=fields.last().split('|').map { it.toIntOrNull()?.takeIf { n -> n>0 } ?: return null }
        return Brand(tile.title,ids.first(),null,region,tile.logoUrl.orEmpty().substringAfter("/w154",""),ids.drop(1))
    }

    fun providerTiles(directory: List<Brand>): List<MediaItem> {
        val pinned=featured.map { brand ->
            val matching=directory.filter { entry ->
                entry.region==brand.region && (entry.provider in brand.providerIds ||
                    key(entry.name)==key(brand.name) && brand.provider!=350)
            }
            val logo=matching.firstOrNull { it.provider==brand.provider }?.icon ?: brand.icon
            brand.copy(icon=logo,otherIds=(brand.otherIds+matching.map { it.provider }).distinct()-brand.provider)
        }
        val used=pinned.flatMap { b -> b.providerIds.map { b.region to it } }.toSet()
        val additions=directory.distinctBy { it.region to it.provider }.filterNot { (it.region to it.provider) in used }
            .sortedWith(compareBy<Brand> { it.name.lowercase() }.thenBy { it.region })
        val counts=(pinned+additions).groupingBy { key(it.name) }.eachCount()
        return pinned.map { it.tile(false) }+additions.map {
            val label=if ((counts[key(it.name)] ?: 0)>1) "${it.name} · ${it.region}" else it.name
            it.copy(name=label).tile(false)
        }
    }
    fun networks(names: Sequence<String>): List<MediaItem> {
        val primary=(broadcast+featured.filter { it.network!=null }).map { it.name }
        return (primary+names.filter { it.isNotBlank() }.distinct().sorted().toList())
            .distinctBy { find(it)?.name ?: key(it) }.map { name ->
                MediaItem("network/$name",name,"Network","Browse shows from $name",ItemKind.CATEGORY,
                    logoUrl=find(name)?.image)
            }
    }
    private val television=setOf(10759,16,35,80,99,18,10751,10762,9648,10763,10764,10765,10766,10767,10768,37)
    fun genre(label: String,tv: Boolean): Int? {
        val name=searchText(label)
        if (tv) when (name) {
            "action","adventure","action adventure" -> return 10759
            "sci fi","science fiction","fantasy","sci fi fantasy" -> return 10765
            "war","politics","war politics" -> return 10768
        }
        return catalogueGenres.entries.firstOrNull { searchText(it.value)==name }?.key
            ?.takeIf { !tv || it in television }
    }
    fun genres(tv: Boolean)=catalogueGenres.filterKeys { if (tv) it in television else it<10759 || it==10770 }
        .values.sorted()
}
