package app.larmu.desktop.linux

import java.nio.file.Files
import java.nio.file.Path
import java.util.TimeZone

/**
 * The system time zone changing while the app runs (plan §2): the JVM reads it once and caches it, so `/etc/localtime` (its link
 * or, as a copied file, its size and time) is compared on each timer pass and, when it changed, the JVM's default is read again
 * and [onChange] runs (the screens show the new local times; alarms keep their own IANA zone, so their instants do not move).
 */
class ZoneWatcher(private val localtime: Path = Path.of("/etc/localtime"), private val onChange: (String) -> Unit) {
    private var last: String? = fingerprint()

    private fun fingerprint(): String? = runCatching {
        if (Files.isSymbolicLink(localtime)) Files.readSymbolicLink(localtime).toString()
        else "${Files.size(localtime)}:${Files.getLastModifiedTime(localtime).toMillis()}"
    }.getOrNull()

    /** Compares now; true when the zone was read again. */
    fun check(): Boolean {
        val now = fingerprint()
        if (now == last) return false
        last = now
        System.setProperty("user.timezone", "") // empty: the next read asks the system again
        TimeZone.setDefault(null)
        onChange(TimeZone.getDefault().id)
        return true
    }
}
