import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OsgiVersionTest {

    @Test
    fun `a release version stays as it is`() {
        assertThat(OsgiVersion.of("2.0.0")).isEqualTo("2.0.0")
    }

    @Test
    fun `a snapshot becomes a qualifier that the build fills in`() {
        assertThat(OsgiVersion.of("2.1.0-SNAPSHOT")).isEqualTo("2.1.0.qualifier")
    }

    @Test
    fun `a local build keeps its suffix as qualifier`() {
        assertThat(OsgiVersion.of("2.0.0-LOCAL")).isEqualTo("2.0.0.LOCAL")
    }

    @Test
    fun `characters a qualifier may not hold become underscores`() {
        assertThat(OsgiVersion.of("2.0.0-rc.1+build")).isEqualTo("2.0.0.rc_1_build")
    }

    @Test
    fun `any other version is left as the build had it, so the build still configures`() {
        assertThat(OsgiVersion.of("2.1")).isEqualTo("2.1")
        assertThat(OsgiVersion.of("2.1-SNAPSHOT")).isEqualTo("2.1.qualifier")
    }
}
