package app.lumen.core.apps

import org.junit.Assert.*
import org.junit.Test

class PackageChangesTest {
    @Test fun conflationNeverLosesAChangeDuringAScan() {
        val changes = PackageChanges()
        changes.mark("before")
        assertNull(changes.drain())
        changes.mark("video")
        changes.mark("music")
        changes.mark("video")
        val scanning = changes.drain()
        changes.mark("video")
        assertEquals(setOf("music", "video"), scanning)
        assertEquals(setOf("video"), changes.drain())
        assertEquals(emptySet<String>(), changes.drain())
    }
}
