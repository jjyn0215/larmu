package app.larmu.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties

/**
 * A small key-value file (java.util.Properties) for the desktop app's own settings and marks, as Android keeps them in
 * SharedPreferences: read once, every write synchronous and atomic (temp file + move), owner-only (600). Never for secrets.
 */
class PrefsFile(private val file: Path) {
    private val props = Properties().apply { if (Files.isRegularFile(file)) Files.newBufferedReader(file).use { load(it) } }

    @Synchronized fun get(key: String): String? = props.getProperty(key)
    @Synchronized fun keys(prefix: String = ""): Set<String> = props.stringPropertyNames().filter { it.startsWith(prefix) }.toSet()

    /** Applies [change] (put null to remove) and writes the file before returning. */
    @Synchronized fun edit(change: (MutableMap<String, String?>) -> Unit) {
        val edits = linkedMapOf<String, String?>()
        change(edits)
        if (edits.isEmpty()) return
        edits.forEach { (k, v) -> if (v == null) props.remove(k) else props.setProperty(k, v) }
        write()
    }

    @Synchronized fun clear() { props.clear(); write() }

    private fun write() {
        DesktopPaths.privateDir(file.parent)
        val tmp = file.resolveSibling(file.fileName.toString() + ".tmp")
        Files.newBufferedWriter(tmp).use { props.store(it, null) }
        runCatching { Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------")) }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
}
