package app.larmu.desktop.engine

import app.larmu.engine.EngineLog
import kotlinx.datetime.Clock
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions

/**
 * Structured, PII-free engine events (the engine only sends IDs, kinds and times) as JSON lines in the state directory, like
 * Android's logcat JSON; the file starts over past [maxBytes]. Owner-only (700 directory, 600 file). Also to stderr with `--verbose`.
 */
class DesktopEngineLog(private val file: Path?, private val verbose: Boolean = false, private val maxBytes: Long = 1_000_000) : EngineLog {
    override fun event(name: String, fields: Map<String, Any?>) {
        val line = buildJsonObject {
            put("at", JsonPrimitive(Clock.System.now().toString()))
            put("event", JsonPrimitive(name))
            fields.forEach { (k, v) -> put(k, when (v) { null -> JsonNull; is Number -> JsonPrimitive(v); is Boolean -> JsonPrimitive(v); else -> JsonPrimitive(v.toString()) }) }
        }.toString()
        if (verbose) System.err.println(line)
        val f = file ?: return
        synchronized(this) {
            runCatching {
                // Owner-only (review 2-10): the directory 700, the file made 600 before anything is in it.
                if (!Files.isDirectory(f.parent)) app.larmu.desktop.DesktopPaths.privateDir(f.parent)
                if (Files.exists(f) && Files.size(f) > maxBytes) Files.move(f, f.resolveSibling(f.fileName.toString() + ".1"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                if (!Files.exists(f)) Files.createFile(f, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                Files.writeString(f, line + "\n", StandardOpenOption.APPEND)
            }
        }
    }
}
