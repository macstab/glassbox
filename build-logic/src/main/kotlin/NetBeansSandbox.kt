import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.zip.CRC32
import java.util.zip.ZipFile

/**
 * A NetBeans of its own for runNetBeans and the NetBeans integration test: the Apache NetBeans IDE,
 * downloaded once per machine, and modules installed into a user directory as the plugin manager
 * installs an NBM.
 */
object NetBeansSandbox {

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
                .first { url ->
                    (url.openConnection() as HttpURLConnection).run {
                        requestMethod = "HEAD"
                        try { responseCode == 200 } finally { disconnect() }
                    }
                }
            source.openStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
            check(partial.renameTo(archive)) { "Cannot move $partial to $archive" }
        }
        root.mkdirs()
        check(ProcessBuilder("unzip", "-q", "-o", archive.absolutePath, "-d", root.absolutePath).inheritIO().start().waitFor() == 0) {
            "Cannot unpack $archive"
        }
        return home
    }

    /**
     * Installs the module of an NBM into a user directory: its files, the module status (enabled)
     * and the install record the plugin manager writes, so Tools > Plugins lists it.
     */
    fun installNbm(nbm: File, userdir: File, codeName: String, version: String) {
        val files = ZipFile(nbm).use { zip ->
            zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("netbeans/") }.map { entry ->
                val name = entry.name.removePrefix("netbeans/")
                val target = File(userdir, name)
                target.parentFile.mkdirs()
                zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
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
