package tv.onibi.app

import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import org.json.JSONArray

/** Use the original template names as slot IDs. Display labels can change at every refresh. */
internal class HomeLayout(context: Context) {
    private val owner = TraktClient(context).connectionKey()
    private val prefs = context.getSharedPreferences("rows_${owner ?: "local"}",Context.MODE_PRIVATE)
    init {
        // Import the unique rows from the retired tab once. Keep explicit Anime preferences
        // for the shared Next Up, Plan to Watch and Genres rows.
        if (!prefs.getBoolean("merged_anime",false)) {
            val unique=setOf("Anime Trending","Anime In Progress Episodes","Anime Most Watched","Search Anime")
            val edit=prefs.edit().putBoolean("merged_anime",true)
            val imported=hidden("anime-lists").intersect(unique)
            if (imported.isNotEmpty()) edit.putStringSet("anime-otaku.hidden",hidden("anime-otaku")+imported)
            val order=runCatching {
                val previous=JSONArray(prefs.getString("anime-lists.order","[]"))
                (0 until previous.length()).map { previous.getString(it) }.filter { it in unique }
            }.getOrDefault(emptyList())
            if (order.isNotEmpty()) {
                val orderKey="anime-otaku.order"
                val rows=runCatching { JSONArray(prefs.getString(orderKey,"[]")) }.getOrElse { JSONArray() }
                if (rows.length()==0) DemoCatalog.sections.last().rows.filterNot { it.title in unique }.forEach { rows.put(it.title) }
                order.forEach { rows.put(it) }
                edit.putString(orderKey,rows.toString())
            }
            edit.apply()
        }
    }
    val revision get() = owner.orEmpty()+"/"+prefs.getLong("revision",0)+"/"+BrowsePerformance.sharp
    fun custom(id: String): Map<String,String> = prefs.all.entries.filter { it.key.startsWith("$id.list:") }
        .associate { it.key.substringAfter('.') to it.value.toString() }.toSortedMap()
    fun hidden(id: String) = prefs.getStringSet("$id.hidden",emptySet()).orEmpty().toSet()
    fun rows(section: Section, all: Boolean=false): List<MediaRow> {
        val templates = section.rows + HomeCollections.templates(section.id) + custom(section.id).keys.map { MediaRow(it,RowStyle.POSTER,emptyList()) }
        val order = runCatching {
            val array = JSONArray(prefs.getString("${section.id}.order","[]"))
            (0 until array.length()).map { array.getString(it) }
        }.getOrDefault(emptyList())
        val defaults=when(section.id) {
            "tv" -> listOf("Providers","TV Shows Recommended","Random Because You Watched TV Shows","In Progress Episodes","Next Episodes","In Progress")
            "movies" -> listOf("Providers","Movies Recommended","Random Because You Watched Movies","In Progress")
            else -> emptyList()
        }
        val priority=order.ifEmpty { defaults }
        val excluded = if (all) emptySet() else hidden(section.id)
        return templates.filterNot { it.title in excluded }.sortedBy { row ->
            priority.indexOf(row.title).takeIf { it>=0 } ?: Int.MAX_VALUE
        }
    }
    private fun save(edit: android.content.SharedPreferences.Editor) {
        edit.putLong("revision",prefs.getLong("revision",0)+1).apply()
    }
    fun move(section: Section,slot: String,delta: Int) {
        val names = rows(section,true).map { it.title }.toMutableList()
        val old = names.indexOf(slot)
        if (old<0 || old+delta !in names.indices) return
        java.util.Collections.swap(names,old,old+delta)
        save(prefs.edit().putString("${section.id}.order",JSONArray(names).toString()))
    }
    fun toggle(id: String,slot: String) {
        val old = hidden(id)
        save(prefs.edit().putStringSet("$id.hidden",if (slot in old) old-slot else old+slot))
    }
    fun add(id: String,list: Pair<Long,String>) {
        save(prefs.edit().putString("$id.list:${list.first}",list.second))
    }
    fun remove(id: String,slot: String) {
        save(prefs.edit().remove("$id.$slot").putStringSet("$id.hidden",hidden(id)-slot))
    }
    fun reset(id: String) {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("$id.") }.forEach { edit.remove(it) }
        save(edit)
    }
}

internal class HomeRowsActivity : ServiceScreen() {
    private val layout by lazy { HomeLayout(this) }
    private var selected: Section? = null
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sections()
    }
    private fun sections() {
        selected = null
        screen("Home rows","Choose a tab to edit its row order and visibility.") {
            for (s in DemoCatalog.sections) action(s.label) { edit(s) }
        }
    }
    private fun edit(s: Section,focus: String?=null) {
        selected = s
        val rows = layout.rows(s,true)
        val custom = layout.custom(s.id)
        val hidden = layout.hidden(s.id)
        screen(s.label,"Select a row to move or hide it. Empty rows stay hidden until content is available.",focus) {
            rows.forEachIndexed { index,row ->
                val slot = row.title
                val label = custom[slot] ?: slot
                action("${index+1}  ·  $label"+if (slot in hidden) "  ·  Hidden" else "",slot) {
                    val options = linkedMapOf<String,()->Unit>()
                    if (index>0) options["Move up"] = { layout.move(s,slot,-1) }
                    if (index<rows.lastIndex) options["Move down"] = { layout.move(s,slot,1) }
                    if (slot in hidden || rows.count { it.title !in hidden }>1)
                        options[if (slot in hidden) "Show" else "Hide"] = { layout.toggle(s.id,slot) }
                    if (slot in custom) options["Remove from Home"] = { layout.remove(s.id,slot) }
                    AlertDialog.Builder(this@HomeRowsActivity).setTitle(label)
                        .setItems(options.keys.toTypedArray()) { _,i -> options.values.elementAt(i)(); edit(s,slot) }.show()
                }
            }
            val client = TraktClient(this@HomeRowsActivity)
            if (!s.id.startsWith("anime-") && client.connected && custom.size<6) action("Add a personal Trakt list") {
                load("Reading Trakt lists…",client::userLists) { lists ->
                    if (lists.isEmpty()) message("No personal lists available.")
                    else AlertDialog.Builder(this@HomeRowsActivity).setTitle("Choose a list")
                        .setItems(lists.map { it.second }.toTypedArray()) { _,i ->
                            layout.add(s.id,lists[i]); edit(s,"list:${lists[i].first}")
                        }.show()
                }
            }
            action("Restore original rows") {
                AlertDialog.Builder(this@HomeRowsActivity).setTitle("Reset ${s.label} on this device?")
                    .setMessage("Custom rows will be removed from Home. Your Trakt lists stay intact.")
                    .setPositiveButton("Reset") { _,_ -> layout.reset(s.id); edit(s) }.setNegativeButton("Cancel",null).show()
            }
            action("Select another tab") { sections() }
        }
    }
    @Deprecated("Fire TV remote")
    override fun onBackPressed() {
        cancelRequest()
        if (selected!=null) sections() else finish()
    }
}
