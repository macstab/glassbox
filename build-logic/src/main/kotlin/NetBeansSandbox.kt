import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * A NetBeans of its own for runNetBeans and the NetBeans integration test: the Apache NetBeans IDE,
 * downloaded once per machine, and modules installed into a user directory as the plugin manager
 * installs an NBM.
 */
object NetBeansSandbox {

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 30_000

    /**
     * Unpacks the NetBeans IDE `release` into `root/netbeans`, downloading it into `downloads` first
     * if needed.
     *
     * @return the installation directory
     */
    fun ensure(root: File, release: String, downloads: File, log: (String) -> Unit): File {
        val home = File(root, "netbeans")
        if (File(home, "bin").isDirectory) {
            return home
        }
        val archive = File(downloads, "netbeans-$release-bin.zip")
        if (!archive.isFile) {
            log("Downloading ${archive.name} (once per machine)…")
            downloads.mkdirs()
            // Into a temporary file first: an interrupted download is never taken for a complete one.
            val partial = File(downloads, "${archive.name}.part")
            // The Apache CDN for current releases, the (much slower) archive for older ones.
            val source = listOf("https://dlcdn.apache.org", "https://archive.apache.org/dist")
                .map { URI("$it/netbeans/netbeans/$release/${archive.name}").toURL() }
                .first { url -> head(url) }
            download(source, partial)
            val expected = sha512Of(URI("$source.sha512").toURL())
            val actual = sha512Of(partial)
            check(actual.equals(expected, ignoreCase = true)) {
                "$partial does not match $source.sha512 (expected $expected, got $actual)"
            }
            check(partial.renameTo(archive)) { "Cannot move $partial to $archive" }
        }
        root.mkdirs()
        // Into a staging directory first, then one atomic rename: a build killed mid-unpack never
        // leaves behind a `home` that looks installed (File(home, "bin").isDirectory) but is not.
        // The archive's own entries are already rooted at "netbeans/", so the extracted tree to
        // rename into place is staging/netbeans, not staging itself.
        val staging = File(root, "netbeans.tmp-${System.nanoTime()}")
        staging.deleteRecursively()
        unzip(archive, staging)
        val extracted = File(staging, "netbeans")
        markExecutable(extracted)
        check(extracted.renameTo(home)) { "Cannot move $extracted to $home" }
        staging.deleteRecursively()
        return home
    }

    /** `true` if `url` answers HEAD with 200 (connect/read timeouts apply; never hangs a build). */
    private fun head(url: URL): Boolean =
        (url.openConnection() as HttpURLConnection).run {
            requestMethod = "HEAD"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            try {
                responseCode == 200
            } finally {
                disconnect()
            }
        }

    /** Downloads `source` into `target`, with connect/read timeouts. */
    private fun download(source: URL, target: File) {
        (source.openConnection() as HttpURLConnection).run {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            connect()
            inputStream.use { input -> target.outputStream().use { input.copyTo(it) } }
        }
    }

    /** The SHA-512 of `file`, lowercase hex. */
    private fun sha512Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-512")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** The SHA-512 a `*.sha512` checksum file at `url` names (its first whitespace-separated token). */
    private fun sha512Of(url: URL): String {
        val text = (url.openConnection() as HttpURLConnection).run {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            connect()
            inputStream.use { it.readBytes().decodeToString() }
        }
        return text.trim().substringBefore(' ').substringBefore('\t')
    }

    /**
     * Extracts `archive` into `destination` (which must not exist yet), refusing any entry whose
     * name would resolve outside `destination` (zip-slip).
     */
    private fun unzip(archive: File, destination: File) {
        val root = destination.toPath().normalize()
        ZipFile(archive).use { zip ->
            for (entry in zip.entries().asSequence()) {
                val target = entryTarget(root, entry.name)
                if (entry.isDirectory) {
                    Files.createDirectories(target)
                } else {
                    Files.createDirectories(target.parent)
                    zip.getInputStream(entry).use { input -> Files.copy(input, target) }
                }
            }
        }
    }

    /** `root.resolve(name)`, refusing to resolve outside `root` (zip-slip). */
    private fun entryTarget(root: Path, name: String): Path {
        val target = root.resolve(name).normalize()
        if (!target.startsWith(root)) {
            throw IllegalStateException("Zip entry escapes its destination: $name")
        }
        return target
    }

    /**
     * Sets the executable bit on every file java.util.zip extracted without one (it does not
     * restore Unix permissions): the IDE's own launcher scripts and the native helpers they start.
     */
    private fun markExecutable(root: File) {
        root.walkTopDown().filter { it.isFile && needsExecutableBit(it.relativeTo(root).invariantSeparatorsPath) }
            .forEach { it.setExecutable(true) }
    }

    private fun needsExecutableBit(relativePath: String): Boolean =
        relativePath.split('/').contains("bin") ||
            relativePath == "platform/lib/nbexec" ||
            relativePath.endsWith(".sh") ||
            relativePath.endsWith(".pl") ||
            relativePath.endsWith(".py")

    /**
     * Installs the module of an NBM into a user directory: its files, the module status (enabled)
     * and the install record the plugin manager writes, so Tools > Plugins lists it.
     */
    fun installNbm(nbm: File, userdir: File, codeName: String, version: String) {
        val root = userdir.toPath().normalize()
        val files = ZipFile(nbm).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("netbeans/") }.map { entry ->
                val name = entry.name.removePrefix("netbeans/")
                val target = entryTarget(root, name)
                Files.createDirectories(target.parent)
                zip.getInputStream(entry).use { input -> Files.copy(input, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
                name
            }.toList()
        }
        val jar = files.first { it.startsWith("modules/") && it.endsWith(".jar") && !it.contains("/ext/") }
        install(userdir, codeName, version, jar, files)
    }

    /** Installs a single module jar, like [installNbm] does for the module of an NBM. */
    fun installJar(jar: File, userdir: File, codeName: String, version: String) {
        val name = "modules/${jar.name}"
        jar.copyTo(File(userdir, name), overwrite = true)
        install(userdir, codeName, version, name, listOf(name))
    }

    private fun install(userdir: File, codeName: String, version: String, jar: String, files: List<String>) {
        val fileName = codeName.replace('.', '-')
        val status = "config/Modules/$fileName.xml"
        File(userdir, status).apply {
            parentFile.mkdirs()
            writeText(
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE module PUBLIC "-//NetBeans//DTD Module Status 1.0//EN" "http://www.netbeans.org/dtds/module-status-1_0.dtd">
                <module name="$codeName">
                    <param name="autoload">false</param>
                    <param name="eager">false</param>
                    <param name="enabled">true</param>
                    <param name="jar">$jar</param>
                    <param name="reloadable">false</param>
                </module>
                """.trimIndent() + "\n",
            )
        }
        val tracked = (files + status).toSortedSet().joinToString("\n") { name ->
            val crc = CRC32().apply { update(File(userdir, name).readBytes()) }.value
            "        <file crc=\"$crc\" name=\"$name\"/>"
        }
        File(userdir, "update_tracking/$fileName.xml").apply {
            parentFile.mkdirs()
            writeText(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<module codename=\"$codeName\">\n" +
                    "    <module_version install_time=\"${System.currentTimeMillis()}\" last=\"true\" origin=\"installer\"" +
                    " specification_version=\"$version\">\n$tracked\n    </module_version>\n</module>\n",
            )
        }
    }

    /** The launcher of a NetBeans installation. */
    fun launcher(home: File): File {
        val windows = System.getProperty("os.name").lowercase().contains("win")
        return File(home, if (windows) "bin/netbeans64.exe" else "bin/netbeans").also { it.setExecutable(true) }
    }
}
