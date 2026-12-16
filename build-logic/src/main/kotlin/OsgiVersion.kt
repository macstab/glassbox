/**
 * The OSGi `Bundle-Version` of a GlassBox version (Eclipse plugin, language server bundle): OSGi
 * allows major.minor.micro and one qualifier of letters, digits, `_` and `-`, so `2.0.0-LOCAL`
 * becomes `2.0.0.LOCAL`, and a snapshot gets the qualifier the build fills in.
 */
object OsgiVersion {

    private val VERSION = Regex("""(\d+)\.(\d+)\.(\d+)(?:-(.+))?""")
    private val NOT_IN_QUALIFIER = Regex("[^A-Za-z0-9_-]")

    fun of(version: String): String {
        // Any other form (-Pversion=2.1) stays as before, so a build with it still configures.
        val match = VERSION.matchEntire(version) ?: return version.replace("-SNAPSHOT", ".qualifier")
        val (major, minor, micro, suffix) = match.destructured
        val base = "$major.$minor.$micro"
        return when (suffix) {
            "" -> base
            "SNAPSHOT" -> "$base.qualifier"
            else -> "$base.${suffix.replace(NOT_IN_QUALIFIER, "_")}"
        }
    }
}
