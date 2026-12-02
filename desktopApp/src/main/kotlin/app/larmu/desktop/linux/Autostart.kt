package app.larmu.desktop.linux

import java.nio.file.Files
import java.nio.file.Path

/**
 * Start at login (plan §2, U2): an XDG autostart entry in the user's own directory (`~/.config/autostart/app.larmu.desktop`), the
 * window hidden (`--background`). The package installs no global autostart. [launcher] is how this app was started: jpackage's
 * `jpackage.app-path`, or the AppImage's `$APPIMAGE`; without one (a Gradle run) it cannot be turned on.
 */
class Autostart(private val dir: Path, private val launcher: () -> String? = ::installedLauncher) {
    private val file: Path get() = dir.resolve(FILE)

    val available: Boolean get() = launcher() != null

    fun enabled(): Boolean = Files.isRegularFile(file) && runCatching { Files.readString(file) }.getOrDefault("").lines().none { it.trim() == "Hidden=true" }

    /** Writes or removes the entry; false when it could not (no launcher, a write error). */
    fun set(on: Boolean): Boolean = runCatching {
        if (!on) { Files.deleteIfExists(file); return true }
        val exec = launcher() ?: return false
        Files.createDirectories(dir)
        Files.writeString(file, entry(exec))
        true
    }.getOrDefault(false)

    companion object {
        const val FILE = "app.larmu.desktop"

        fun entry(exec: String) = """
            |[Desktop Entry]
            |Type=Application
            |Name=Larmu
            |Exec=${quote(exec)} --background
            |Icon=app.larmu
            |Terminal=false
            |StartupWMClass=app.larmu
            |X-GNOME-Autostart-enabled=true
            |""".trimMargin()

        /** Desktop Entry `Exec` quoting: a path with spaces or reserved characters in double quotes. */
        fun quote(s: String): String = if (s.none { it.isWhitespace() || it in "\"'\\`$<>|&;()*?#~=%" }) s
            else "\"" + s.replace("\\", "\\\\\\\\").replace("\"", "\\\"").replace("`", "\\`").replace("$", "\\$") + "\""

        fun installedLauncher(): String? = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }
            ?: System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }
    }
}
