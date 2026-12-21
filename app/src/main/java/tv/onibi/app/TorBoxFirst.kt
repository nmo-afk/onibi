package tv.onibi.app

/**
 * One title search. Only [initial] is submitted on entry. Provider jobs are inert until
 * the viewer asks for them or autoplay exhausts a successful library lookup.
 */
internal class TorBoxFirst(
    jobs: List<Adapter>,
    cloudState: DiscoveryState?,
    autoplay: Boolean
) {
    private val library = jobs.singleOrNull { it.key == SourceRegistry.CLOUD }
    private val other = jobs.filterNot { it.key == SourceRegistry.CLOUD }

    // With automatic reads off and no snapshot, keep the manual check available.
    // A disconnected, disabled or excluded library leaves ordinary discovery intact.
    val showLibrary = library != null || cloudState == DiscoveryState.PAUSED ||
        (!autoplay && cloudState == DiscoveryState.CHECK)
    val initial: List<Adapter> = if (showLibrary) listOfNotNull(library) else other
    val remaining: List<Adapter> = if (showLibrary) other else emptyList()

    companion object {
        // Prefer a verified saved pack before considering resolution. An unknown
        // size cannot beat a known size at the same resolution.
        val fileOrder = compareByDescending<StreamChoice> { it.match == Match.PACK }
            .thenByDescending { it.match == Match.CHECKED }
            .thenByDescending { it.resolution ?: 0 }
            .thenBy { it.bytes?.takeIf { bytes -> bytes > 0 } ?: Long.MAX_VALUE }

        // A timeout, cancellation, account error or cooldown is not evidence of a miss.
        fun canExpand(state: DiscoveryState?) = when (state) {
            DiscoveryState.FOUND, DiscoveryState.EMPTY, DiscoveryState.FILTERED, DiscoveryState.CONFLICT -> true
            else -> false
        }
    }
}
