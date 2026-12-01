package app.larmu.desktop

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/**
 * Where the desktop app keeps its files (XDG Base Directory, plan §2): the ledger in `$XDG_DATA_HOME/larmu` (default
 * `~/.local/share/larmu`), settings and the fallback credentials in `$XDG_CONFIG_HOME/larmu`, the lock and socket in
 * `$XDG_RUNTIME_DIR`. Directories this app makes are 700.
 */
class DesktopPaths(private val env: (String) -> String? = System::getenv, private val home: Path = Path.of(System.getProperty("user.home"))) {
    private fun xdg(name: String, default: String): Path = env(name)?.takeIf { it.startsWith("/") }?.let(Path::of) ?: home.resolve(default)

    val data: Path get() = xdg("XDG_DATA_HOME", ".local/share").resolve(APP)
    val config: Path get() = xdg("XDG_CONFIG_HOME", ".config").resolve(APP)
    val state: Path get() = xdg("XDG_STATE_HOME", ".local/state").resolve(APP)
    val autostart: Path get() = xdg("XDG_CONFIG_HOME", ".config").resolve("autostart")

    /** `$XDG_RUNTIME_DIR` (per user, 700 by the session); without one a private directory under the temp dir. */
    val runtime: Path get() = env("XDG_RUNTIME_DIR")?.takeIf { it.startsWith("/") }?.let(Path::of)
        ?: Path.of(System.getProperty("java.io.tmpdir")).resolve("$APP-${System.getProperty("user.name")}")

    val ledger: Path get() = data.resolve("larmu.db")

    companion object {
        const val APP = "larmu"

        /** Makes [dir] (and its parents) and keeps it owner-only. */
        fun privateDir(dir: Path): Path {
            Files.createDirectories(dir)
            runCatching { Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------")) }
            return dir
        }
    }
}
