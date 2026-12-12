package tv.onibi.app

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PublicMediaCacheTest {
    @get:Rule val root = TemporaryFolder()

    @Test fun onlyPublicFeedsCanBeRestoredAndTheyAreScopedToTheBackend() {
        val disk = PublicMediaCache(root.root)
        var direct: String? = null
        fun service(host: String) = TmdbClient({ direct }, {}, { _, _ ->
            OnibiHttp.Response(200, """{"results":[{"id":1,"title":"One","poster_path":"/one.jpg"}]}""")
        }, "https://$host/api/tmdb", disk)
        val items = service("a.example").discovery(false, true)
        assertEquals(items, service("a.example").cachedDiscovery(false, true))
        assertTrue(service("a.example").cachedDiscovery(true, true).isEmpty())
        assertTrue(service("b.example").cachedDiscovery(false, true).isEmpty())
        direct = "other-connection"
        assertTrue(service("a.example").cachedDiscovery(false, true).isEmpty())
    }

    @Test fun expiredBrokenOrOversizedEntriesAreCacheMisses() {
        val disk = PublicMediaCache(root.root)
        disk.write("a", byteArrayOf(1, 2), 1)
        assertNull(disk.read("a", 2, 1))
        disk.write("a", byteArrayOf(1, 2), 2)
        assertNull(disk.read("a", 1, 1))
        disk.write("b", byteArrayOf(3), 2)
        val stored = root.root.listFiles()!!.single().listFiles()!!.single()
        assertTrue(stored.setLastModified(1L))
        assertNull(disk.read("b", 2, 1))
    }

    @Test fun cacheBudgetEvictsAnOlderImageAndPreservesTheNewOne() {
        val disk = PublicMediaCache(root.root, capacity = 4)
        disk.write("old", byteArrayOf(1, 2), 4)
        disk.write("new", byteArrayOf(3, 4, 5), 4)
        assertNull(disk.read("old", 4, 1))
        assertArrayEquals(byteArrayOf(3, 4, 5), disk.read("new", 4, 1))
    }
}
