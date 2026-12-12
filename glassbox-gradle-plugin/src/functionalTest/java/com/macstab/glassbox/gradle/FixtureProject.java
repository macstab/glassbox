/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;

/** A small consumer project for TestKit builds, written with the Kotlin DSL. */
final class FixtureProject {

  static final String CURRENT_GRADLE = "current";

  /** The GlassBox version this build publishes to the local repository the fixtures use. */
  static final String VERSION = System.getProperty("glassbox.version");

  static final String CALCULATOR =
      """
      package com.acme.shop;

      import com.macstab.glassbox.GlassBox;
      import java.math.BigDecimal;
      import java.util.HashMap;
      import java.util.Map;

      public class PriceCalculator {
        @GlassBox("cache is reset per scenario")
        private final Map<String, BigDecimal> cache = new HashMap<>();

        public BigDecimal price(String code, BigDecimal base) {
          return cache.computeIfAbsent(code, c -> applyDiscount(base));
        }

        @GlassBox("exercised by the test")
        private BigDecimal applyDiscount(BigDecimal price) {
          return price.multiply(new BigDecimal("0.9"));
        }

        @GlassBox(value = "exercised by the test", constructors = true)
        private static final class RateKey {
          @GlassBox("exercised by the test") private final String code;

          RateKey(String code) {
            this.code = code;
          }
        }
      }
      """;

  static final String CALCULATOR_TEST =
      """
      package com.acme.shop.pricing;

      import static org.junit.jupiter.api.Assertions.assertEquals;
      import static org.junit.jupiter.api.Assertions.assertTrue;
      import static org.mockito.ArgumentMatchers.any;
      import static org.mockito.Mockito.mock;
      import static org.mockito.Mockito.when;

      import com.acme.shop.PriceCalculator;
      import java.lang.reflect.Modifier;
      import java.math.BigDecimal;
      import org.junit.jupiter.api.Test;

      class PriceCalculatorTest {
        @Test
        void privateMethod() {
          assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
        }

        @Test
        void privateField() {
          PriceCalculator calculator = new PriceCalculator();
          calculator.price("EUR", BigDecimal.TEN);
          assertEquals(1, calculator.cache.size());
          calculator.cache.clear();
          assertTrue(calculator.cache.isEmpty());
        }

        @Test
        void privateNestedClass() {
          assertEquals("EUR", new PriceCalculator.RateKey("EUR").code);
        }

        @Test
        void mockitoInlineMock() {
          PriceCalculator calculator = mock(PriceCalculator.class);
          when(calculator.applyDiscount(any())).thenReturn(BigDecimal.ONE);
          assertEquals(BigDecimal.ONE, calculator.applyDiscount(BigDecimal.TEN));
        }

        @Test
        void reflectionSeesPublic() throws Exception {
          assertTrue(
              Modifier.isPublic(
                  PriceCalculator.class.getDeclaredMethod("applyDiscount", BigDecimal.class)
                      .getModifiers()));
        }
      }
      """;

  private final Path dir;
  private int toolchain = 17;
  private int daemonJdk = 21;
  private boolean applyPlugin = true;
  private String plugins = "";
  private String extraBuild = "";
  private String extraSettings = "";
  private final Map<String, String> files = new LinkedHashMap<>();

  private FixtureProject(Path dir) {
    this.dir = dir;
    files.put("src/main/java/com/acme/shop/PriceCalculator.java", CALCULATOR);
    files.put("src/test/java/com/acme/shop/pricing/PriceCalculatorTest.java", CALCULATOR_TEST);
  }

  static FixtureProject in(Path dir) {
    return new FixtureProject(dir);
  }

  FixtureProject toolchain(int jdk) {
    this.toolchain = jdk;
    return this;
  }

  FixtureProject daemonJdk(int jdk) {
    this.daemonJdk = jdk;
    return this;
  }

  FixtureProject withoutGlassBox() {
    this.applyPlugin = false;
    return this;
  }

  FixtureProject plugins(String pluginLines) {
    this.plugins = pluginLines;
    return this;
  }

  FixtureProject build(String script) {
    this.extraBuild = extraBuild + "\n" + script;
    return this;
  }

  FixtureProject settings(String script) {
    this.extraSettings = extraSettings + "\n" + script;
    return this;
  }

  FixtureProject file(String path, String content) {
    files.put(path, content);
    return this;
  }

  Path dir() {
    return dir;
  }

  FixtureProject write() {
    write("settings.gradle.kts", "rootProject.name = \"shop\"\n" + extraSettings + "\n");
    write("gradle.properties", gradleProperties());
    write("build.gradle.kts", buildScript());
    files.forEach(this::write);
    return this;
  }

  GradleRunner runner(String gradleVersion, String... arguments) {
    GradleRunner runner =
        GradleRunner.create()
            .withProjectDir(dir.toFile())
            .withPluginClasspath()
            .withTestKitDir(Path.of(System.getProperty("glassbox.testKitDir")).toFile())
            .withArguments(List.of(arguments));
    if (gradleVersion != null && !CURRENT_GRADLE.equals(gradleVersion)) {
      runner = runner.withGradleVersion(gradleVersion);
      if (gradleVersion.startsWith("8.")) {
        // TestKit of Gradle 8 refuses a Java agent in the daemon together with the configuration
        // cache; coverage is measured on the current Gradle version only.
        write("gradle.properties", gradleProperties(daemonJdk, false));
      }
    }
    return runner;
  }

  /**
   * Runs a build that runs next to others (@Execution(CONCURRENT)), once more if its daemon could
   * not be reached: under that load a Windows runner sometimes misses the connect timeout of a
   * daemon the client just started. Any other failure, and every failed assertion, is reported at
   * once.
   */
  static BuildResult buildConcurrently(GradleRunner runner) {
    try {
      return runner.build();
    } catch (RuntimeException e) {
      if (!unreachableDaemon(e)) {
        throw e;
      }
      return runner.build();
    }
  }

  private static boolean unreachableDaemon(Throwable failure) {
    for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
      String name = cause.getClass().getSimpleName();
      if (name.equals("DaemonInitialConnectException")
          || name.equals("NoUsableDaemonFoundException")) {
        return true;
      }
    }
    return false;
  }

  static List<String> gradleVersions() {
    return List.of(System.getProperty("glassbox.gradleVersions").split(","));
  }

  static String jdkHome(int jdk) {
    if (jdk == eaJdk()) {
      return System.getProperty("glassbox.jdkEa").replace('\\', '/');
    }
    return System.getProperty("glassbox.jdk" + jdk).replace('\\', '/');
  }

  /** Consumer toolchains under test: the LTS releases, the latest GA and the early-access JDK. */
  static List<Integer> toolchains() {
    List<Integer> result = new ArrayList<>(List.of(17, 21, 25, 27));
    if (eaJdk() > 0) {
      result.add(eaJdk());
    }
    return result;
  }

  /** The feature version of the early-access JDK, or 0 if none is configured. */
  static int eaJdk() {
    String home = System.getProperty("glassbox.jdkEa", "");
    if (home.isBlank()) {
      return 0;
    }
    try {
      for (String line : Files.readAllLines(Path.of(home, "release"))) {
        if (line.startsWith("JAVA_VERSION=")) {
          String version = line.substring("JAVA_VERSION=".length()).replace("\"", "");
          return Integer.parseInt(version.split("[.\\-+]")[0]);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read the release file of " + home, e);
    }
    throw new IllegalStateException("No JAVA_VERSION in " + home + "/release");
  }

  private String gradleProperties() {
    return gradleProperties(daemonJdk);
  }

  /** Daemon JVM and the JDK installations every fixture build may use as toolchains. */
  static String gradleProperties(int daemonJdk) {
    return gradleProperties(daemonJdk, true);
  }

  private static String gradleProperties(int daemonJdk, boolean coverage) {
    // The daemon TestKit starts for this build loads the plugin classes under test, so coverage
    // of the plugin needs the JaCoCo agent on that daemon's JVM args, not on this JVM's.
    String jacocoAgent =
        coverage
            // Forward slashes: a backslash is an escape character in gradle.properties, and a
            // Windows
            // path would arrive as D:aglassbox... (as the JDK homes above, jdkHome).
            ? System.getProperty("glassbox.functionalTestJacocoAgent", "").replace('\\', '/')
            : "";
    return "org.gradle.java.home="
        + jdkHome(daemonJdk)
        + "\norg.gradle.java.installations.paths="
        + String.join(",", toolchains().stream().map(FixtureProject::jdkHome).toList())
        + "\norg.gradle.java.installations.auto-detect=false"
        + "\norg.gradle.java.installations.auto-download=false"
        + "\norg.gradle.jvmargs=-Xmx512m"
        + (jacocoAgent.isEmpty() ? "" : " " + jacocoAgent)
        // Read by fixture build scripts that depend on a published GlassBox library.
        + "\nglassbox.version="
        + VERSION
        + "\n";
  }

  private String buildScript() {
    String annotationJar = System.getProperty("glassbox.annotationJar").replace('\\', '/');
    return """
    plugins {
        java
        %s
        %s
    }

    group = "com.acme"
    version = "1.0.0"

    java {
        toolchain {
            languageVersion = JavaLanguageVersion.of(%d)
        }
    }

    repositories {
        mavenCentral()
    }

    dependencies {
        compileOnly(files("%s"))
        testImplementation(platform("org.junit:junit-bom:6.1.3"))
        testImplementation("org.junit.jupiter:junit-jupiter")
        testRuntimeOnly("org.junit.platform:junit-platform-launcher")
        testImplementation("org.mockito:mockito-core:5.25.0")
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        jvmArgs("-XX:+EnableDynamicAgentLoading", "-Xshare:off")
    }

    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
    %s
    """
        .formatted(
            applyPlugin ? "id(\"com.macstab.glassbox\")" : "",
            plugins,
            toolchain,
            annotationJar,
            extraBuild);
  }

  private void write(String relative, String content) {
    try {
      Path file = dir.resolve(relative);
      Files.createDirectories(file.getParent());
      Files.writeString(file, content);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
