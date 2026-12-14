package tv.onibi.app

import android.os.Bundle

internal class SourceProvidersActivity : ServiceScreen() {
    private val storage by lazy { SourceProviders(this) }
    private var selected: SourceProvider? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        listProviders()
    }

    private fun listProviders(restore: String? = null) {
        selected = null
        screen("Stream providers", "Results appear as they arrive. Autoplay prefers the order below unless fastest provider is enabled.", restore) {
            val providers = storage.read()
            if (providers.isEmpty()) note("Add a compatible stream provider to find sources from a title.")
            for ((index, provider) in providers.withIndex()) {
                action("${index + 1}. ${provider.name}  ·  ${if (provider.enabled) "Enabled" else "Disabled"}", provider.id) {
                    editProvider(provider)
                }
            }
            action("Add provider") { addProvider() }
        }
    }

    private fun addProvider() {
        screen("Add a stream provider", "Enter the manifest URL for a Stremio-compatible provider you use.") {
            val address = field("HTTPS manifest URL", privateValue = true)
            action("Verify and add") {
                val url = address.text.toString()
                load("Checking provider…", { storage.add(url) }) { listProviders(it.id) }
            }
            action("Back to providers") { listProviders() }
        }
    }

    private fun editProvider(provider: SourceProvider) {
        selected = provider
        val list = storage.read()
        val index = list.indexOfFirst { it.id == provider.id }
        if (index < 0) return listProviders()
        screen(provider.name, "Priority ${index + 1} of ${list.size}") {
            action(if (provider.enabled) "Disable provider" else "Enable provider") {
                update(list.map {
                    if (it.id != provider.id) it
                    else SourceProvider(it.id, it.name, it.manifest, !it.enabled)
                }, provider.id)
            }
            if (index > 0) action("Move up") { move(list, index, index - 1) }
            if (index < list.lastIndex) action("Move down") { move(list, index, index + 1) }
            action("Remove provider") {
                android.app.AlertDialog.Builder(this@SourceProvidersActivity)
                    .setMessage("Remove this provider from Onibi?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove") { _, _ ->
                        update(list.filterNot { it.id == provider.id }, null)
                    }.show()
            }
            action("Back to providers") { listProviders(provider.id) }
        }
    }

    private fun move(providers: List<SourceProvider>, from: Int, to: Int) {
        val order = providers.toMutableList()
        val provider = order.removeAt(from)
        order.add(to, provider)
        update(order, provider.id)
    }

    private fun update(providers: List<SourceProvider>, restore: String?) {
        load("Saving providers…", { storage.save(providers) }) { listProviders(restore) }
    }

    @Deprecated("The app uses the standard Back action.")
    override fun onBackPressed() {
        cancelRequest()
        if (selected != null) listProviders(selected?.id) else finish()
    }
}
