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

    /**
     * `$XDG_RUNTIME_DIR/larmu` (the session's per-user directory, review 2-6); without one `larmu-<user>` under the temp dir —
     * shared with every user, so [secureDir] checks it is this user's own real directory before anything goes in it.
     */
    val runtime: Path get() = env("XDG_RUNTIME_DIR")?.takeIf { it.startsWith("/") }?.let { Path.of(it).resolve(APP) }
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

        /**
         * Keeps [file] owner-only (600): made so before anything is in it, an existing one (0.1.1 left the ledger 664 under the
         * umask) narrowed. SQLite gives its journal and WAL files the database file's mode.
         */
        fun privateFile(file: Path): Path {
            val owner = PosixFilePermissions.fromString("rw-------")
            runCatching { Files.createFile(file, PosixFilePermissions.asFileAttribute(owner)) }
            runCatching { Files.setPosixFilePermissions(file, owner) }
            return file
        }

        /** An existing [file] narrowed to 600; one that is not there stays so (never made: SQLite's side files come and go). */
        fun narrowFile(file: Path) {
            runCatching { Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------")) }
        }

        /**
         * [privateDir] that must hold: [dir] is a real directory (not a symbolic link), owned by this user, owner-only afterwards —
         * else [IllegalStateException] and the app does not start (another user's or a planted directory in `/tmp` would get
         * the lock and the socket).
         */
        fun secureDir(dir: Path, user: String = System.getProperty("user.name")): Path {
            runCatching { Files.createDirectories(dir.parent) }
            runCatching { Files.createDirectory(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))) }
            check(!Files.isSymbolicLink(dir) && Files.isDirectory(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS)) { "$dir is not a directory of its own" }
            val owner = Files.getOwner(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS).name
            check(owner == user) { "$dir belongs to $owner, not $user" }
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwx------"))
            check(Files.getPosixFilePermissions(dir, java.nio.file.LinkOption.NOFOLLOW_LINKS) == PosixFilePermissions.fromString("rwx------")) { "$dir is not owner-only" }
            return dir
        }
    }
}
