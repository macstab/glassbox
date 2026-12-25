/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Enumeration;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.BuildTask;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.macstab.glassbox.rules.OpenedCopies;

/** End-to-end behaviour of the Gradle plugin on the current Gradle version. */
class GlassBoxPluginFunctionalTest {

  @TempDir Path dir;

  @Test
  void testsUseOpenedClassesWhileTheJarKeepsTheCompilerOutput() throws IOException {
    FixtureProject project = FixtureProject.in(dir).write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    Path jar = dir.resolve("build/libs/shop-1.0.0.jar");
    Path classes = dir.resolve("build/classes/java/main");
    int compared = 0;
    try (ZipFile zip = new ZipFile(jar.toFile())) {
      Enumeration<? extends ZipEntry> entries = zip.entries();
      while (entries.hasMoreElements()) {
        ZipEntry entry = entries.nextElement();
        if (entry.getName().endsWith(".class")) {
          try (InputStream in = zip.getInputStream(entry)) {
            assertThat(in.readAllBytes())
                .as(entry.getName())
                .isEqualTo(Files.readAllBytes(classes.resolve(entry.getName())));
            compared++;
          }
        }
      }
    }
    assertThat(compared).isGreaterThanOrEqualTo(2);
    assertThat(Files.readString(dir.resolve("build/glassbox/reports/main.json")))
        .contains("com.acme.shop.PriceCalculator.applyDiscount(java.math.BigDecimal)")
        .contains("cache is reset per scenario")
        .doesNotContain(dir.toString());
    assertThat(Files.readString(dir.resolve("build/glassbox/reports/leaks.json")))
        .contains("\"leaks\": []");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"glassboxClasses", "glassboxLibrariesTest", "jar", "verifyGlassBoxNoLeak"})
  void aPolicyFileOfAnotherVersionIsReportedThroughTheGradleLogger(String task) throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                // The daemon carries java.util.logging into the build log; cut that path, so that only
                // a warning handed to the task's own logger reaches the output. (Reflection: here
                // "java" is the Java plugin's extension.)
                // The logger is held here: java.util.logging keeps its loggers weakly.
                val julLogger = Class.forName("java.util.logging.Logger")
                    .getMethod("getLogger", String::class.java)
                    .invoke(null, "com.macstab.glassbox.rules.PolicyJson")
                fun julToBuildLog(on: Boolean) {
                    julLogger.javaClass.getMethod("setUseParentHandlers", Boolean::class.javaPrimitiveType)
                        .invoke(julLogger, on)
                }
                tasks.named("glassboxPolicy") {
                    doLast {
                        julToBuildLog(false)
                        val file = layout.buildDirectory.file("glassbox/policy.json").get().asFile
                        file.writeText(
                            file.readText().replace(
                                Regex("\\"severities\\"\\\\s*:\\\\s*\\\\{\\\\s*\\\\}"),
                                "\\"severities\\": {\\"GB9999\\": \\"ERROR\\"}"))
                    }
                }
                tasks.named("%s") { doLast { julToBuildLog(true) } }
                """
                    .formatted(task))
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, task).build();

    assertThat(result.task(":" + task).getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    // A line of its own, from the logger of the task (the last one of the build): javac's warning
    // for the same file starts with the path of the source.
    assertThat(result.getOutput())
        .containsPattern(
            "(?m)^> Task :"
                + task
                + "\\R(?:.*\\R)*?GlassBox policy ignores what this version does not know"
                + " \\(rule GB9999\\)");
  }

  @Test
  void aCustomBuildDirectoryWritesTheOpenedClassesLocationMarker() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .build("layout.buildDirectory.set(layout.projectDirectory.dir(\"out\"))")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxClasses").build();

    assertThat(result.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(dir.resolve("out/glassbox/classes/main/com/acme/shop/PriceCalculator.class"))
        .exists();
    // Relative to the project, as OpenedCopies.locate resolves it: the cache entry stays
    // relocatable, and a renamed build directory is found without guessing "build" or "target".
    // Then the fingerprint of the main sources and the policy that OpenedCopies compares to tell
    // a stale copy from a fresh one.
    assertThat(Files.readString(dir.resolve("out/glassbox/opened-classes.location")))
        .startsWith("out/glassbox/classes/main\nformat=4\n")
        .contains("root=src/main/java")
        .contains("file=src/main/java/com/acme/shop/PriceCalculator.java");
  }

  @Test
  void aCommentOnlyEditRerunsGlassboxClassesAndTheMarkerChanges() throws IOException {
    FixtureProject project = FixtureProject.in(dir).write();
    project.runner(CURRENT_GRADLE, "glassboxClasses", "--no-watch-fs").build();
    String before = Files.readString(dir.resolve("build/glassbox/opened-classes.location"));

    Path main = dir.resolve("src/main/java/com/acme/shop/PriceCalculator.java");
    Files.writeString(main, "// a comment\n" + Files.readString(main));
    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxClasses", "--no-watch-fs").build();

    assertThat(result.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(Files.readString(dir.resolve("build/glassbox/opened-classes.location")))
        .isNotEqualTo(before);
  }

  @Test
  void glassboxFingerprintRunsBeforeCompileJavaAndGlassboxClasses() {
    FixtureProject project = FixtureProject.in(dir).write();

    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxClasses").build();

    List<String> order = result.getTasks().stream().map(BuildTask::getPath).toList();
    assertThat(order.indexOf(":glassboxFingerprint")).isLessThan(order.indexOf(":compileJava"));
    assertThat(order.indexOf(":compileJava")).isLessThan(order.indexOf(":glassboxClasses"));
  }

  @Test
  void aFakeCompileKotlinTaskMustRunAfterGlassboxFingerprint() {
    // The snapshot covers every language, but compileJava is the only compile task ordered after
    // it. A real compileKotlin task runs before compileJava (compileJava depends on it), so
    // without its own rule it could read sources glassboxFingerprint has not snapshotted yet. A
    // fake task of that name keeps this hermetic: it does not need the Kotlin plugin to resolve.
    FixtureProject project =
        FixtureProject.in(dir)
            .build("tasks.register(\"compileKotlin\") {\n    doLast {}\n}\n")
            .write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, "compileKotlin", "glassboxFingerprint").build();

    List<String> order = result.getTasks().stream().map(BuildTask::getPath).toList();
    assertThat(order.indexOf(":glassboxFingerprint")).isLessThan(order.indexOf(":compileKotlin"));
  }

  @Test
  void aSourceSavedAfterTheSnapshotButBeforeCompileMakesTheOpenedClassesStale() throws IOException {
    // The bug this guards: a save landing between the fingerprint and compilation must never look
    // fresh, because the marker would then record code newer than the actual opened classes.
    // editAfterSnapshot stands in for an edit landing in that exact window: ordered after
    // glassboxFingerprint (so the marker still records the code from before it) but before
    // compileJava (so the opened classes reflect the edit, and the two sides fall out of step).
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register("editAfterSnapshot") {
                    mustRunAfter(tasks.named("glassboxFingerprint"))
                    doLast {
                        file("src/main/java/com/acme/shop/PriceCalculator.java")
                            .appendText("\\n// edited after the snapshot\\n")
                    }
                }
                tasks.named("compileJava") {
                    dependsOn("editAfterSnapshot")
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxClasses").build();

    List<String> order = result.getTasks().stream().map(BuildTask::getPath).toList();
    assertThat(order.indexOf(":glassboxFingerprint"))
        .isLessThan(order.indexOf(":editAfterSnapshot"));
    assertThat(order.indexOf(":editAfterSnapshot")).isLessThan(order.indexOf(":compileJava"));
    Path annotation = Path.of(System.getProperty("glassbox.annotationJar"));
    List<Path> classpath = List.of(dir.resolve("build/classes/java/main"), annotation);
    OpenedCopies.Result copies = OpenedCopies.testClasspath(dir, classpath);
    assertThat(copies.warning())
        .contains("are older than")
        .contains("PriceCalculator.java changed since the last build");
  }

  @Test
  void aNewProjectVersionMakesTheOpenedClassesStaleUntilGlassboxClassesRunsAgain() {
    // With closeExpired the version decides what is opened: the marker digests it with the policy.
    FixtureProject project =
        FixtureProject.in(dir).build("version = findProperty(\"appVersion\") ?: \"1.0.0\"").write();
    project.runner(CURRENT_GRADLE, "glassboxClasses").build();
    Path annotation = Path.of(System.getProperty("glassbox.annotationJar"));
    List<Path> classpath = List.of(dir.resolve("build/classes/java/main"), annotation);
    assertThat(OpenedCopies.testClasspath(dir, classpath).warning()).isNull();

    project.runner(CURRENT_GRADLE, "glassboxPolicy", "-PappVersion=1.1.0").build();

    assertThat(OpenedCopies.testClasspath(dir, classpath).warning())
        .contains("the GlassBox configuration or the project version changed since the last build");
    BuildResult rebuilt =
        project.runner(CURRENT_GRADLE, "glassboxClasses", "-PappVersion=1.1.0").build();
    assertThat(rebuilt.task(":glassboxFingerprint").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(OpenedCopies.testClasspath(dir, classpath).warning()).isNull();
  }

  @Test
  void testsUseOpenedInterfacesAnnotationTypesAndPrivateInterfaceMethods() {
    FixtureProject project =
        FixtureProject.in(dir)
            .file(
                "src/main/java/com/acme/shop/Port.java",
                """
                package com.acme.shop;

                import com.macstab.glassbox.GlassBox;

                @GlassBox("exercised by the test")
                interface Port {
                  default int send(int value) {
                    return twice(value);
                  }

                  @GlassBox("exercised by the test")
                  private int twice(int value) {
                    return 2 * value;
                  }

                  @GlassBox("exercised by the test")
                  private static int scale(int value) {
                    return 10 * value;
                  }
                }
                """)
            .file(
                "src/main/java/com/acme/shop/Marker.java",
                """
                package com.acme.shop;

                import com.macstab.glassbox.GlassBox;

                @GlassBox("exercised by the test")
                @interface Marker {}
                """)
            .file(
                "src/test/java/com/acme/shop/pricing/PortTest.java",
                """
                package com.acme.shop.pricing;

                import static org.junit.jupiter.api.Assertions.assertEquals;

                import com.acme.shop.Port;
                import org.junit.jupiter.api.Test;

                class PortTest {
                  @com.acme.shop.Marker
                  @Test
                  void privateInterfaceMethods() {
                    Port port = new Port() {};
                    assertEquals(6, port.twice(3));
                    assertEquals(6, port.send(3));
                    assertEquals(30, Port.scale(3));
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void blackboxTestModulesSeeOpenedElementsOfPackagesTheModuleDoesNotExport() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .file(
                "src/main/java/module-info.java",
                """
                module com.acme.shop {
                  exports com.acme.shop;
                  requires static com.macstab.glassbox.annotation;
                }
                """)
            .file(
                "src/main/java/com/acme/shop/internal/Ledger.java",
                """
                package com.acme.shop.internal;

                import com.macstab.glassbox.GlassBox;

                public class Ledger {
                  @GlassBox("exercised by the test") private int entries = 3;
                }
                """)
            .file(
                "src/test/java/module-info.java",
                """
                open module com.acme.shop.test {
                  requires com.acme.shop;
                  requires org.junit.jupiter.api;
                }
                """)
            .file(
                "src/test/java/com/acme/shop/pricing/PriceCalculatorTest.java",
                """
                package com.acme.shop.pricing;

                import static org.junit.jupiter.api.Assertions.assertEquals;

                import com.acme.shop.internal.Ledger;
                import org.junit.jupiter.api.Test;

                class PriceCalculatorTest {
                  @Test
                  void internalPackage() {
                    assertEquals(3, new Ledger().entries);
                    assertEquals(
                        "com.acme.shop.test", PriceCalculatorTest.class.getModule().getName());
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    // The published module keeps its descriptor: the internal package stays unexported.
    try (ZipFile zip = new ZipFile(dir.resolve("build/libs/shop-1.0.0.jar").toFile())) {
      try (InputStream in = zip.getInputStream(zip.getEntry("module-info.class"))) {
        assertThat(in.readAllBytes())
            .isEqualTo(
                Files.readAllBytes(dir.resolve("build/classes/java/main/module-info.class")));
      }
    }
  }

  @Test
  void testsExtendSealedTypesOpenedWithUnseal() {
    FixtureProject project =
        FixtureProject.in(dir)
            .file(
                "src/main/java/com/acme/shop/Discount.java",
                """
                package com.acme.shop;

                import com.macstab.glassbox.GlassBox;

                @GlassBox(value = "exercised by the test", unseal = true)
                public sealed interface Discount permits Percent {
                  int apply(int price);
                }
                """)
            .file(
                "src/main/java/com/acme/shop/Percent.java",
                """
                package com.acme.shop;

                public record Percent(int value) implements Discount {
                  public int apply(int price) {
                    return price - price * value / 100;
                  }
                }
                """)
            .file(
                "src/test/java/com/acme/shop/pricing/DiscountTest.java",
                """
                package com.acme.shop.pricing;

                import static org.junit.jupiter.api.Assertions.assertEquals;

                import com.acme.shop.Discount;
                import org.junit.jupiter.api.Test;

                class DiscountTest {
                  record Free() implements Discount {
                    public int apply(int price) {
                      return 0;
                    }
                  }

                  @Test
                  void aTestImplementation() {
                    assertEquals(0, new Free().apply(10));
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void withoutThePluginTheTestsDoNotCompile() {
    FixtureProject project = FixtureProject.in(dir).withoutGlassBox().write();

    BuildResult result = project.runner(CURRENT_GRADLE, "compileTestJava").buildAndFail();

    assertThat(result.getOutput()).contains("private access");
  }

  @Test
  void accessRulesAreEnforcedWhileTheTestsCompile() {
    FixtureProject allowed =
        FixtureProject.in(dir.resolve("allowed"))
            .build("glassbox { access { testClasses.add(\"{outer}Test\") } }")
            .write();
    FixtureProject denied =
        FixtureProject.in(dir.resolve("denied"))
            .build("glassbox { access { denyTestPackages.add(\".*\\\\.pricing\") } }")
            .write();

    BuildResult ok = allowed.runner(CURRENT_GRADLE, "test").build();
    BuildResult failed = denied.runner(CURRENT_GRADLE, "compileTestJava").buildAndFail();

    assertThat(ok.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(failed.getOutput())
        .contains("PriceCalculatorTest.java:17: error: [GB0202]")
        .contains(
            "com.acme.shop.PriceCalculator.applyDiscount(java.math.BigDecimal): test class"
                + " com.acme.shop.pricing.PriceCalculatorTest is not allowed by the project's"
                + " GlassBox access rules");
  }

  @Test
  void tasksAreUpToDateAndReactToTheRightChanges() throws IOException {
    // Without file-system watching: the edits below happen within milliseconds of the previous
    // build.
    FixtureProject project = FixtureProject.in(dir).write();
    project.runner(CURRENT_GRADLE, "test", "--no-watch-fs").build();

    BuildResult again = project.runner(CURRENT_GRADLE, "test", "--no-watch-fs").build();
    assertThat(again.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(again.task(":test").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);

    Path test = dir.resolve("src/test/java/com/acme/shop/pricing/PriceCalculatorTest.java");
    Files.writeString(
        test,
        Files.readString(test)
            .replace("class PriceCalculatorTest", "final class PriceCalculatorTest"));
    BuildResult testChanged = project.runner(CURRENT_GRADLE, "test", "--no-watch-fs").build();
    assertThat(testChanged.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(testChanged.task(":compileTestJava").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);

    Path main = dir.resolve("src/main/java/com/acme/shop/PriceCalculator.java");
    Files.writeString(main, Files.readString(main).replace("0.9", "0.8"));
    BuildResult mainChanged =
        project.runner(CURRENT_GRADLE, "glassboxClasses", "--no-watch-fs").build();
    assertThat(mainChanged.task(":compileJava").getOutcome())
        .as(mainChanged.getOutput())
        .isEqualTo(TaskOutcome.SUCCESS);
    assertThat(mainChanged.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void excludingGlassboxClassesFailsTheDependentTaskWithAClearMessage() {
    FixtureProject project = FixtureProject.in(dir).write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, "compileTestJava", "-x", "glassboxClasses").buildAndFail();

    assertThat(result.getOutput())
        .contains("GlassBox: the opened classes are needed for")
        .contains("glassboxClasses")
        .doesNotContain("Configuration cache problems");
  }

  @Test
  void excludingTheLibrariesTaskOfASuiteFailsTheDependentTaskWithAClearMessage() {
    FixtureProject project = FixtureProject.in(dir).write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, "test", "-x", "glassboxLibrariesTest").buildAndFail();

    assertThat(result.getOutput())
        .contains("GlassBox: the opened classes are needed for")
        .contains("glassboxLibrariesTest")
        .doesNotContain("Configuration cache problems");
  }

  @Test
  void disablingTheLibrariesTaskOfASuiteFailsTheDependentTaskWithAClearMessage() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build("tasks.named(\"glassboxLibrariesTest\") { enabled = false }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "compileTestJava").buildAndFail();

    assertThat(result.getOutput())
        .contains("GlassBox: the opened classes are needed for compileTestJava")
        .contains("glassboxLibrariesTest did not run in this build: it is disabled");
  }

  @Test
  void disablingGlassboxClassesFailsTheDependentTaskWithAClearMessage() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build("tasks.named(\"glassboxClasses\") { enabled = false }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "compileTestJava").buildAndFail();

    assertThat(result.getOutput()).contains("GlassBox: the opened classes are needed for");
  }

  @Test
  void excludingGlassboxClassesFailsCleanlyWithTheConfigurationCache() {
    FixtureProject project = FixtureProject.in(dir).write();

    BuildResult first =
        project
            .runner(CURRENT_GRADLE, "test", "-x", "glassboxClasses", "--configuration-cache")
            .buildAndFail();
    BuildResult second =
        project
            .runner(CURRENT_GRADLE, "test", "-x", "glassboxClasses", "--configuration-cache")
            .buildAndFail();

    assertThat(first.getOutput())
        .contains("GlassBox: the opened classes are needed for")
        .doesNotContain("Configuration cache problems");
    assertThat(second.getOutput())
        .contains("GlassBox: the opened classes are needed for")
        .doesNotContain("Configuration cache problems");
  }

  @Test
  void reusesTheConfigurationCache() {
    FixtureProject project = FixtureProject.in(dir).write();

    BuildResult first = project.runner(CURRENT_GRADLE, "check", "--configuration-cache").build();
    BuildResult second = project.runner(CURRENT_GRADLE, "check", "--configuration-cache").build();

    assertThat(first.getOutput()).contains("Configuration cache entry stored");
    assertThat(second.getOutput()).contains("Configuration cache entry reused");
    assertThat(second.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    // The jar is UP_TO_DATE too, so its self-check (a plain action of the task) did not run
    // again; that is safe only because it already ran, on this same content, when the jar was
    // last written.
    assertThat(second.task(":jar").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
  }

  @Test
  void buildCacheEntriesAreRelocatable() {
    Path cache = dir.resolve("shared-cache");
    String settings =
        "buildCache { local { directory = file(\""
            + cache.toString().replace('\\', '/')
            + "\") } }";
    FixtureProject first = FixtureProject.in(dir.resolve("first")).settings(settings).write();
    FixtureProject second = FixtureProject.in(dir.resolve("second")).settings(settings).write();

    first.runner(CURRENT_GRADLE, "test", "--build-cache").build();
    BuildResult relocated = second.runner(CURRENT_GRADLE, "test", "--build-cache").build();

    // glassboxPolicy and glassboxFingerprint are not cacheable (tiny outputs); what they write is
    // relocatable, so everything that consumes it still comes from the cache.
    assertThat(relocated.task(":glassboxPolicy").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(relocated.task(":compileJava").getOutcome()).isEqualTo(TaskOutcome.FROM_CACHE);
    assertThat(relocated.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.FROM_CACHE);
    assertThat(relocated.task(":compileTestJava").getOutcome()).isEqualTo(TaskOutcome.FROM_CACHE);
  }

  @Test
  void aBuildCacheHitFromARelocatedCopyWithDifferentTimestampsIsFresh() throws IOException {
    // The bug this guards: a build cache hit (another checkout, or CI's shared cache) restores
    // glassboxClasses' marker and sources with a different build's modification times, so an IDE
    // that still decided staleness by mtime reported every fresh copy as stale.
    Path cache = dir.resolve("shared-cache");
    String settings =
        "buildCache { local { directory = file(\""
            + cache.toString().replace('\\', '/')
            + "\") } }";
    FixtureProject first = FixtureProject.in(dir.resolve("first")).settings(settings).write();
    first.runner(CURRENT_GRADLE, "glassboxClasses", "--build-cache").build();

    FixtureProject second = FixtureProject.in(dir.resolve("second")).settings(settings).write();
    touch(second.dir(), System.currentTimeMillis() + 3_600_000);
    BuildResult relocated =
        second.runner(CURRENT_GRADLE, "glassboxClasses", "--build-cache").build();

    assertThat(relocated.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.FROM_CACHE);
    Path annotation = Path.of(System.getProperty("glassbox.annotationJar"));
    List<Path> classpath = List.of(second.dir().resolve("build/classes/java/main"), annotation);
    OpenedCopies.Result result = OpenedCopies.testClasspath(second.dir(), classpath);
    assertThat(result.warning()).isNull();
    assertThat(result.classpath()).startsWith(second.dir().resolve("build/glassbox/classes/main"));
  }

  /** Sets every regular file below {@code dir} to the same modification time. */
  private static void touch(Path dir, long millis) throws IOException {
    try (Stream<Path> files = Files.walk(dir)) {
      for (Path file : files.filter(Files::isRegularFile).toList()) {
        Files.setLastModifiedTime(file, FileTime.fromMillis(millis));
      }
    }
  }

  @Test
  void failsWhenAnOpenedClassLeaksIntoAnArtifact() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Jar>("leakyJar") {
                    archiveClassifier = "leaky"
                    from(tasks.named("glassboxClasses"))
                }
                tasks.assemble { dependsOn("leakyJar") }
                """)
            .write();

    // build, not check, so assemble builds leakyJar; check alone would never need it.
    BuildResult result = project.runner(CURRENT_GRADLE, "build").buildAndFail();

    // leakyJar checks its own output as soon as it is written; the build never reaches the
    // aggregate verifyGlassBoxNoLeak.
    assertThat(result.task(":leakyJar").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.task(":verifyGlassBoxNoLeak")).isNull();
    assertThat(result.getOutput())
        .contains("[GB0601] shop-1.0.0-leaky.jar!/com/acme/shop/PriceCalculator.class")
        .contains("GlassBox-opened version");
  }

  @Test
  void anArtifactWithAnUnreadableNestedArchiveIsNotReportedAsALeak() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Jar>("leakyJar") {
                    archiveClassifier = "leaky"
                    // A STORED entry whose general purpose flag claims a trailing data
                    // descriptor: valid zip tooling never writes this, but ZipInputStream
                    // refuses it with a ZipException ("only DEFLATED entries can have EXT
                    // descriptor"). No opened class is anywhere in this jar.
                    val fixture = layout.buildDirectory.dir("fixture").get().asFile
                    val garbage = File(fixture, "BOOT-INF/lib/garbage.jar")
                    garbage.parentFile.mkdirs()
                    garbage.writeBytes(
                        byteArrayOf(
                            80, 75, 3, 4, 20, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                            0, 0, 0, 0, 5, 0, 0, 0, 116, 46, 98, 105, 110, 1, 2, 3, 4, 80, 75, 7,
                            8, 0, 0, 0, 0, 4, 0, 0, 0, 4, 0, 0, 0))
                    from(fixture)
                }
                tasks.assemble { dependsOn("leakyJar") }
                """)
            .write();

    // build, not check, so assemble builds leakyJar; check alone would never need it.
    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput())
        .contains("GlassBox: artifacts not checked:")
        .contains("[GB0603] shop-1.0.0-leaky.jar!/BOOT-INF/lib/garbage.jar")
        .doesNotContain("GlassBox: opened classes leaked into produced artifacts:");
  }

  @Test
  void aLeakAndAnUnreadableNestedArchiveAreBothReported() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Jar>("leakyJar") {
                    archiveClassifier = "leaky"
                    from(tasks.named("glassboxClasses"))
                    // A STORED entry whose general purpose flag claims a trailing data
                    // descriptor: valid zip tooling never writes this, but ZipInputStream
                    // refuses it with a ZipException ("only DEFLATED entries can have EXT
                    // descriptor"). No opened class is anywhere in this entry.
                    val fixture = layout.buildDirectory.dir("fixture").get().asFile
                    val garbage = File(fixture, "BOOT-INF/lib/garbage.jar")
                    garbage.parentFile.mkdirs()
                    garbage.writeBytes(
                        byteArrayOf(
                            80, 75, 3, 4, 20, 0, 8, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                            0, 0, 0, 0, 5, 0, 0, 0, 116, 46, 98, 105, 110, 1, 2, 3, 4, 80, 75, 7,
                            8, 0, 0, 0, 0, 4, 0, 0, 0, 4, 0, 0, 0))
                    from(fixture)
                }
                tasks.assemble { dependsOn("leakyJar") }
                """)
            .write();

    // build, not check, so assemble builds leakyJar; check alone would never need it.
    BuildResult result = project.runner(CURRENT_GRADLE, "build").buildAndFail();

    // The leak fails the build, but it must not hide the not-checked report from the same run:
    // both are built before either is logged or thrown.
    assertThat(result.getOutput())
        .contains("GlassBox: opened classes leaked into produced artifacts:")
        .contains("[GB0601] shop-1.0.0-leaky.jar!/com/acme/shop/PriceCalculator.class")
        .contains("GlassBox: artifacts not checked:")
        .contains("[GB0603] shop-1.0.0-leaky.jar!/BOOT-INF/lib/garbage.jar");
  }

  @Test
  void aCustomZipPackingTheOpenedClassesFailsTheBuildAtThatZipTask() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Zip>("leakyZip") {
                    archiveClassifier = "leaky"
                    from(tasks.named("glassboxClasses"))
                }
                tasks.assemble { dependsOn("leakyZip") }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "assemble").buildAndFail();

    assertThat(result.task(":leakyZip").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput())
        .contains("[GB0601] shop-1.0.0-leaky.zip!/com/acme/shop/PriceCalculator.class")
        .contains("GlassBox-opened version");
  }

  @Test
  void theApplicationDistributionsReportNothingAsNotChecked() {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("application")
            .build("application { mainClass = \"com.acme.shop.PriceCalculator\" }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    // distZip is a real zip, read like any other archive; nothing in it leaks. distTar is a
    // plain (ustar) tar, which LeakVerifier cannot read as an archive, but it holds the jars their
    // own archive tasks have verified and nothing GlassBox wrote: there is nothing it could miss.
    assertThat(result.task(":distZip").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":distTar").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput())
        .doesNotContain("[GB0603]")
        .doesNotContain("artifacts not checked")
        .doesNotContain("GlassBox: opened classes leaked into produced artifacts:");
  }

  @Test
  void aTarThatPacksTheOpenedClassesIsStillReportedAsNotChecked() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Tar>("openedTar") {
                    archiveClassifier = "opened"
                    from(tasks.named("glassboxClasses"))
                }
                tasks.assemble { dependsOn("openedTar") }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.getOutput())
        .contains("GlassBox: artifacts not checked:")
        .contains("[GB0603]")
        .contains("shop-1.0.0-opened.tar");
  }

  @Test
  void checkDoesNotBuildTheApplicationPluginsDistributionArchives() {
    // Both are AbstractArchiveTask, so the aggregate verification used to take them as its
    // artifacts input, which made check build them even though nothing else needs them.
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("application")
            .build("application { mainClass = \"com.acme.shop.PriceCalculator\" }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "check").build();

    assertThat(result.task(":check").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":distZip")).isNull();
    assertThat(result.task(":distTar")).isNull();
  }

  @Test
  void anArchiveThatDependsOnBuildDoesNotCycleThroughTheAggregateVerification() {
    // verifyGlassBoxNoLeak used to depend on every AbstractArchiveTask, including this one,
    // closing a cycle: build -> check -> verifyGlassBoxNoLeak -> bundle -> build.
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Zip>("bundle") {
                    dependsOn(tasks.build)
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "check").build();

    assertThat(result.task(":check").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":bundle")).isNull();
  }

  @Test
  void anArchiveThatDependsOnBuildCanStillBeBuiltDirectlyWithoutACycle() {
    // Requesting bundle itself (rather than check, which never needs it) pulls
    // verifyGlassBoxNoLeak into the graph through bundle -> build -> check, so ordering it after
    // every archive, bundle included, would be a genuine cycle: Gradle would refuse to even start
    // running, instead of reaching bundle's own self-check below.
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Zip>("bundle") {
                    archiveClassifier = "bundle"
                    from(tasks.named("glassboxClasses"))
                    dependsOn(tasks.build)
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "bundle").buildAndFail();

    assertThat(result.task(":bundle").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput())
        .contains("[GB0601] shop-1.0.0-bundle.zip!/com/acme/shop/PriceCalculator.class")
        .contains("GlassBox-opened version");
  }

  @Test
  void archivesSharingTheSameDependencyChainDoNotWarnWithoutTheConfigurationCache() {
    // Two archives depending on build, a diamond back to verifyGlassBoxNoLeak through check: both
    // mustRunAfter's provider and getArtifacts's Callable walk this shared chain, without the
    // configuration cache, at task-graph build and execution time respectively, exactly where
    // getTaskDependencies() runs on a realized Task. --warning-mode=fail turns any Gradle
    // deprecation that call might trigger into a build failure instead of a log line to miss.
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Zip>("bundleA") {
                    archiveBaseName = "bundleA"
                    dependsOn(tasks.build)
                }
                tasks.register<Zip>("bundleB") {
                    archiveBaseName = "bundleB"
                    dependsOn(tasks.build)
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "check", "--warning-mode=fail").build();

    assertThat(result.task(":check").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":bundleA")).isNull();
    assertThat(result.task(":bundleB")).isNull();
  }

  @Test
  void aProjectDependencyDoesNotBuildTheOtherProjectsPublicationArtifactsOrVerification() {
    FixtureProject project =
        FixtureProject.in(dir)
            .settings("include(\"a\")")
            .build("dependencies { testImplementation(project(\":a\")) }")
            .file(
                "a/build.gradle.kts",
                """
                plugins {
                    java
                    id("com.macstab.glassbox")
                }
                java {
                    toolchain { languageVersion = JavaLanguageVersion.of(17) }
                    withSourcesJar()
                    withJavadocJar()
                }
                repositories { mavenCentral() }
                """)
            .file(
                "a/src/main/java/com/acme/a/Thing.java",
                """
                package com.acme.a;

                public class Thing {}
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test").build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    // :a:jar is needed on the test classpath and is built, checking itself on the way; the rest
    // of :a's archives and its own aggregate verification are not, because nothing here needs
    // them built.
    assertThat(result.task(":a:jar").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":a:javadocJar")).isNull();
    assertThat(result.task(":a:sourcesJar")).isNull();
    assertThat(result.task(":a:verifyGlassBoxNoLeak")).isNull();
  }

  @Test
  void leakVerificationCanOnlyBeDisabledExplicitlyAndThenWarns() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                glassbox { failOnLeak = false }
                tasks.register<Jar>("leakyJar") {
                    archiveClassifier = "leaky"
                    from(tasks.named("glassboxClasses"))
                }
                tasks.assemble { dependsOn("leakyJar") }
                """)
            .write();

    // build, not check, so assemble builds leakyJar; check alone would never need it.
    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.getOutput())
        .contains("[GB0602] leak verification is disabled")
        .contains("GB0601");

    // The warning is not cached away: every build warns, not only the first one.
    BuildResult second = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(second.task(":verifyGlassBoxNoLeak").getOutcome())
        .isNotEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(second.getOutput())
        .contains("[GB0602] leak verification is disabled")
        .contains("GB0601");
  }

  @Test
  void theEngineInTheMainCodeFailsTheBuildWithFailOnLeakOffAndOnlyAllowGlassBoxInMainAcceptsIt() {
    String localRepo = Path.of(System.getProperty("glassbox.localRepo")).toUri().toString();
    String build =
        """
        repositories { maven { url = uri("%s") } }
        dependencies { implementation("com.macstab.glassbox:glassbox-api:${property("glassbox.version")}") }

        glassbox {
            javacPlugin = false
            failOnLeak = false
            allowGlassBoxInMain = %s
        }
        """;
    String misuse =
        """
        package com.acme.shop;
        public class Misuse {
          com.macstab.glassbox.api.Visibility level = com.macstab.glassbox.api.Visibility.PUBLIC;
        }
        """;
    FixtureProject refused =
        FixtureProject.in(dir)
            .build(build.formatted(localRepo, "false"))
            .file("src/main/java/com/acme/shop/Misuse.java", misuse)
            .write();

    // GB0212 is no leak: failOnLeak = false is announced (GB0602), but does not govern it.
    BuildResult result = refused.runner(CURRENT_GRADLE, "build").buildAndFail();

    assertThat(result.getOutput())
        .contains("[GB0602] leak verification is disabled")
        .contains("GlassBox: GlassBox's test API or engine is in the main code:")
        .contains("GB0212")
        .doesNotContain("opened classes leaked into produced artifacts");

    FixtureProject allowed =
        FixtureProject.in(dir)
            .build(build.formatted(localRepo, "true"))
            .file("src/main/java/com/acme/shop/Misuse.java", misuse)
            .write();

    BuildResult accepted = allowed.runner(CURRENT_GRADLE, "build").build();

    assertThat(accepted.getOutput()).contains("[GB0212] the check that GlassBox's test API");
  }

  @Test
  void turningFailOnLeakBackOnReRunsTheSelfCheckOfAnUnchangedLeakingJar() throws IOException {
    FixtureProject project = leakyJarFixture().build("glassbox { failOnLeak = false }").write();

    BuildResult lenient = project.runner(CURRENT_GRADLE, "assemble").build();
    assertThat(lenient.task(":leakyJar").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);

    Path buildFile = dir.resolve("build.gradle.kts");
    Files.writeString(
        buildFile, Files.readString(buildFile).replace("failOnLeak = false", "failOnLeak = true"));

    BuildResult strict = project.runner(CURRENT_GRADLE, "assemble").buildAndFail();

    // leakyJar's own content did not change, only failOnLeak did; its self-check must run again
    // with the new verdict rather than reuse the lenient build's UP_TO_DATE outcome above.
    assertThat(strict.task(":leakyJar").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(strict.getOutput()).contains("[GB0601]").contains("GlassBox-opened version");
  }

  @Test
  void assembleAloneChecksTheJarWithoutRunningTheAggregateVerification() {
    // jar itself packs the opened classes, so a leak only the archive's own self-check (not just
    // its success) can prove ran: without it, this leaking jar would build and assemble
    // silently, the same as a clean one.
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.jar {
                    duplicatesStrategy = DuplicatesStrategy.INCLUDE
                    from(tasks.named("glassboxClasses"))
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "assemble").buildAndFail();

    // The archive's own self-check ran as part of writing the jar and caught the leak on its
    // own; the aggregate verifyGlassBoxNoLeak, part of check and publishing only, was never part
    // of this build.
    assertThat(result.task(":jar").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.task(":verifyGlassBoxNoLeak")).isNull();
    assertThat(result.getOutput()).contains("[GB0601]").contains("GlassBox-opened version");
  }

  @Test
  void sourcesJarAloneSucceedsOnAFreshProject() {
    FixtureProject project = FixtureProject.in(dir).build("java { withSourcesJar() }").write();

    BuildResult result = project.runner(CURRENT_GRADLE, "sourcesJar").build();

    // sourcesJar packs the source directories, not the main classes: nothing else schedules
    // glassboxPolicy, so the archive's own self-check must still find the policy it needs.
    assertThat(result.task(":sourcesJar").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aCustomZipFromSourcesAloneSucceedsOnAFreshProject() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Zip>("sourcesZip") {
                    from("src/main")
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "sourcesZip").build();

    assertThat(result.task(":sourcesZip").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void excludingVerificationStillChecksAnArchiveBuiltInTheSameBuild() {
    FixtureProject project = leakyJarFixture().write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, "build", "-x", "verifyGlassBoxNoLeak").buildAndFail();

    assertThat(result.task(":leakyJar").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.task(":verifyGlassBoxNoLeak")).isNull();
    assertThat(result.getOutput()).contains("[GB0601]").contains("GlassBox-opened version");
  }

  @Test
  void disablingVerificationStillChecksAnArchiveBuiltInTheSameBuild() {
    FixtureProject project =
        leakyJarFixture()
            .build("tasks.named(\"verifyGlassBoxNoLeak\") { enabled = false }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").buildAndFail();

    // leakyJar fails before Gradle's non-continuing build even starts verifyGlassBoxNoLeak,
    // scheduled after it; it never appears in the result at all, the same as if it had been
    // excluded.
    assertThat(result.task(":leakyJar").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.task(":verifyGlassBoxNoLeak")).isNull();
    assertThat(result.getOutput()).contains("[GB0601]").contains("GlassBox-opened version");
  }

  @Test
  void anOnlyIfNoOpOnVerificationStillChecksAnArchiveBuiltInTheSameBuild() {
    // Unlike -x and enabled = false, onlyIf is not a graph fact and so is never checked by
    // VerificationWiring's whenReady guard; but that guard no longer protects archives at all,
    // so this is not a gap for them any more: the archive's own self-check is not mediated by
    // verifyGlassBoxNoLeak's onlyIf in the first place.
    FixtureProject project =
        leakyJarFixture()
            .build("tasks.named(\"verifyGlassBoxNoLeak\") { onlyIf { false } }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").buildAndFail();

    // leakyJar fails before Gradle's non-continuing build even starts verifyGlassBoxNoLeak,
    // scheduled after it; its onlyIf is never even evaluated.
    assertThat(result.task(":leakyJar").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.task(":verifyGlassBoxNoLeak")).isNull();
    assertThat(result.getOutput()).contains("[GB0601]").contains("GlassBox-opened version");
  }

  private static final String PUBLISHING_TASK =
      """
      tasks.register("artifactoryPublish") {
          group = "publishing"
      }
      """;

  @Test
  void publishingWithTheVerificationExcludedFailsTheBuild() {
    FixtureProject project = FixtureProject.in(dir).build(PUBLISHING_TASK).write();

    BuildResult result =
        project
            .runner(CURRENT_GRADLE, "artifactoryPublish", "-x", "verifyGlassBoxNoLeak", "--dry-run")
            .buildAndFail();

    assertThat(result.getOutput())
        .contains(
            "verifyGlassBoxNoLeak was excluded or disabled, but this build publishes an archive")
        .contains("GB0602");
  }

  @Test
  void aKnownPublisherWithoutAGroupIsGuardedToo() {
    FixtureProject project =
        FixtureProject.in(dir).build("tasks.register(\"publishPlugins\")\n").write();

    BuildResult result =
        project
            .runner(CURRENT_GRADLE, "publishPlugins", "-x", "verifyGlassBoxNoLeak", "--dry-run")
            .buildAndFail();

    assertThat(result.getOutput())
        .contains(
            "verifyGlassBoxNoLeak was excluded or disabled, but this build publishes an archive");
  }

  @Test
  void aTaskThatOnlyStartsWithPublishIsNotGuarded() {
    FixtureProject project =
        FixtureProject.in(dir).build("tasks.register(\"publishDocs\")\n").write();

    BuildResult result =
        project
            .runner(CURRENT_GRADLE, "publishDocs", "-x", "verifyGlassBoxNoLeak", "--dry-run")
            .build();

    assertThat(result.getOutput()).doesNotContain("was excluded or disabled");
  }

  @Test
  void publishingWithTheVerificationDisabledFailsTheBuild() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(PUBLISHING_TASK + "tasks.named(\"verifyGlassBoxNoLeak\") { enabled = false }\n")
            .write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, "artifactoryPublish", "--dry-run").buildAndFail();

    assertThat(result.getOutput())
        .contains(
            "verifyGlassBoxNoLeak was excluded or disabled, but this build publishes an archive");
  }

  @Test
  void publishingWithTheVerificationExcludedOnlyWarnsWhenLeakFailuresAreTurnedOff() {
    // The jar it publishes announces GB0602 when it is built.
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                PUBLISHING_TASK
                    + "tasks.named(\"artifactoryPublish\") { dependsOn(\"jar\") }\n"
                    + "glassbox { failOnLeak = false }\n")
            .write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, "artifactoryPublish", "-x", "verifyGlassBoxNoLeak").build();

    assertThat(result.getOutput())
        .contains("[GB0602] leak verification is disabled (glassbox.failOnLeak = false)")
        .doesNotContain("was excluded or disabled");
  }

  @Test
  void aBuildThatPublishesNothingMayExcludeTheVerification() {
    FixtureProject project = FixtureProject.in(dir).build(PUBLISHING_TASK).write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, "build", "-x", "verifyGlassBoxNoLeak").build();

    assertThat(result.task(":verifyGlassBoxNoLeak")).isNull();
    assertThat(result.getOutput()).doesNotContain("was excluded or disabled");
  }

  private FixtureProject leakyJarFixture() {
    return FixtureProject.in(dir)
        .build(
            """
            tasks.register<Jar>("leakyJar") {
                archiveClassifier = "leaky"
                from(tasks.named("glassboxClasses"))
            }
            tasks.assemble { dependsOn("leakyJar") }
            """);
  }

  @Test
  void theJavacPluginReportsInvalidDeclarationsAtTheSourceLine() {
    FixtureProject project =
        FixtureProject.in(dir)
            .file(
                "src/main/java/com/acme/shop/Color.java",
                """
                package com.acme.shop;
                import com.macstab.glassbox.GlassBox;
                enum Color {
                  RED;
                  @GlassBox("exercised by the test") Color() {}
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "compileJava").buildAndFail();

    assertThat(result.getOutput()).contains("Color.java:5: error: [GB0101]");
  }

  @Test
  void requiredAuditDataIsCheckedByTheJavacPluginAndOptionalOtherwise() {
    FixtureProject required =
        FixtureProject.in(dir.resolve("required"))
            .build("glassbox { requiredAudit = listOf(\"risk\") }")
            .write();
    FixtureProject optional = FixtureProject.in(dir.resolve("optional")).write();

    BuildResult failed = required.runner(CURRENT_GRADLE, "compileJava").buildAndFail();
    BuildResult ok = optional.runner(CURRENT_GRADLE, "compileJava").build();

    assertThat(failed.getOutput())
        .contains("[GB0108] com.acme.shop.PriceCalculator.cache:")
        .contains("the project's GlassBox policy requires audit data: risk;");
    assertThat(ok.getOutput()).doesNotContain("GB0108");
  }

  @Test
  void aDispatchConflictFailsTheBuildAtTheSourceLines() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .file(
                "src/main/java/com/acme/shop/SpecialCalculator.java",
                """
                package com.acme.shop;
                import java.math.BigDecimal;
                public class SpecialCalculator extends PriceCalculator {
                  public BigDecimal applyDiscount(BigDecimal price) { return price; }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxClasses").buildAndFail();

    Path sources = dir.toRealPath().resolve("src/main/java/com/acme/shop");
    // Worded like the Maven plugin, and the report is named by its plain path.
    assertThat(result.getOutput())
        .contains("GlassBox: found ")
        .contains(" error(s):")
        .contains("Report: " + dir.toRealPath().resolve("build"))
        .doesNotContain("Report: file:")
        .contains(
            sources.resolve("PriceCalculator.java")
                + ":16: [GB0301] com.acme.shop.PriceCalculator.applyDiscount(java.math.BigDecimal)")
        .contains(
            "com.acme.shop.SpecialCalculator declares the same method ("
                + sources.resolve("SpecialCalculator.java")
                + ":4)");
  }

  @Test
  void onlyConfiguredSuitesSeeTheOpenedClasses() {
    String suite =
        """
        testing {
            suites {
                register<JvmTestSuite>("integrationTest") {
                    useJUnitJupiter("6.1.3")
                    dependencies { implementation(project()) }
                }
            }
        }
        """;
    String integrationTest =
        """
        package com.acme.shop.it;
        import static org.junit.jupiter.api.Assertions.assertEquals;
        import com.acme.shop.PriceCalculator;
        import java.math.BigDecimal;
        import org.junit.jupiter.api.Test;
        class PriceCalculatorIT {
          @Test void opened() {
            assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
          }
        }
        """;
    FixtureProject configured =
        FixtureProject.in(dir.resolve("configured"))
            .build(suite + "\nglassbox { suites = listOf(\"test\", \"integrationTest\") }")
            .file(
                "src/integrationTest/java/com/acme/shop/it/PriceCalculatorIT.java", integrationTest)
            .write();
    FixtureProject notConfigured =
        FixtureProject.in(dir.resolve("not-configured"))
            .build(suite)
            .file(
                "src/integrationTest/java/com/acme/shop/it/PriceCalculatorIT.java", integrationTest)
            .write();

    BuildResult ok = configured.runner(CURRENT_GRADLE, "integrationTest").build();
    BuildResult failed = notConfigured.runner(CURRENT_GRADLE, "integrationTest").buildAndFail();

    assertThat(ok.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(failed.getOutput()).contains("private access");
  }

  @Test
  void suitesAndJavacPluginSetAfterEagerTaskRealizationStillTakeEffect() {
    // tasks.withType<JavaCompile> { ... } with a trailing action realizes every already
    // registered JavaCompile task immediately; it must not freeze the suites and javacPlugin
    // read by those tasks before the glassbox {} block below runs.
    String localRepo = Path.of(System.getProperty("glassbox.localRepo")).toUri().toString();
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                repositories { maven { url = uri("%s") } }
                dependencies { implementation("com.macstab.glassbox:glassbox-api:${property("glassbox.version")}") }

                tasks.withType<JavaCompile> { options.encoding = "UTF-8" }

                glassbox {
                    suites = listOf()
                    javacPlugin = false
                }
                """
                    .formatted(localRepo))
            .file(
                "src/main/java/com/acme/shop/Misuse.java",
                """
                package com.acme.shop;
                public class Misuse {
                  // Would fail compileJava with [GB0212] if the javac plugin ran.
                  com.macstab.glassbox.api.Visibility level = com.macstab.glassbox.api.Visibility.PUBLIC;
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test").buildAndFail();

    // suites = listOf() took effect: the test source set no longer sees the opened classes, so
    // the private access in the default fixture's test fails to compile.
    assertThat(result.task(":compileJava").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":compileTestJava").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput()).contains("private access");
    // javacPlugin = false took effect: otherwise compileJava would have failed with [GB0212].
    assertThat(result.getOutput()).doesNotContain("GB0212");
  }

  @Test
  void aSuiteRegisteredAfterEagerTaskRealizationStillSeesTheOpenedClasses() {
    // tasks.withType<JavaCompile> { ... } realizes compileIntegrationTestJava the moment the
    // jvm-test-suite below registers it, which is before glassboxLibrariesIntegrationTest exists
    // if that task is only registered when the suite's source set is configured.
    String suite =
        """
        tasks.withType<JavaCompile> { options.encoding = "UTF-8" }

        testing {
            suites {
                register<JvmTestSuite>("integrationTest") {
                    useJUnitJupiter("6.1.3")
                    dependencies { implementation(project()) }
                }
            }
        }

        glassbox {
            suites = listOf("test", "integrationTest")
        }
        """;
    String integrationTest =
        """
        package com.acme.shop.it;
        import static org.junit.jupiter.api.Assertions.assertEquals;
        import com.acme.shop.PriceCalculator;
        import java.math.BigDecimal;
        import org.junit.jupiter.api.Test;
        class PriceCalculatorIT {
          @Test void opened() {
            assertEquals(new BigDecimal("9.0"), new PriceCalculator().applyDiscount(BigDecimal.TEN));
          }
        }
        """;
    FixtureProject project =
        FixtureProject.in(dir)
            .build(suite)
            .file(
                "src/integrationTest/java/com/acme/shop/it/PriceCalculatorIT.java", integrationTest)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "integrationTest").build();

    assertThat(result.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aSuiteNotConfiguredDoesNotRunItsLibrariesTask() {
    String suite =
        """
        testing {
            suites {
                register<JvmTestSuite>("integrationTest") {
                    useJUnitJupiter("6.1.3")
                    dependencies { implementation(project()) }
                }
            }
        }
        """;
    String integrationTest =
        """
        package com.acme.shop.it;
        import static org.junit.jupiter.api.Assertions.assertTrue;
        import org.junit.jupiter.api.Test;
        class SmokeIT {
          @Test void runs() {
            assertTrue(true);
          }
        }
        """;
    FixtureProject project =
        FixtureProject.in(dir)
            .build(suite)
            .file("src/integrationTest/java/com/acme/shop/it/SmokeIT.java", integrationTest)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "integrationTest").build();

    assertThat(result.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":glassboxLibrariesIntegrationTest")).isNull();
    assertThat(result.task(":glassboxClasses")).isNull();
  }

  @Test
  void everyPublishTaskRunsTheLeakVerificationFirst() {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("`maven-publish`")
            .build(
                """
                publishing {
                    publications { create<MavenPublication>("maven") { from(components["java"]) } }
                    repositories { maven { url = uri(layout.buildDirectory.dir("repo")) } }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "publish", "--dry-run").build();

    assertThat(result.getOutput()).contains(":verifyGlassBoxNoLeak SKIPPED");
  }

  @Test
  void aPublishingTaskRunsTheLeakVerificationFirstEvenWithoutThatNamePrefix() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register("artifactoryPublish") {
                    group = "publishing"
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "artifactoryPublish", "--dry-run").build();

    assertThat(result.getOutput()).contains(":verifyGlassBoxNoLeak SKIPPED");
  }

  @Test
  void aTaskThatOnlyHasPublishInItsNameIsNoPublishingAndSchedulesNoVerification() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register("publishDocs") {
                    doLast { println("docs published") }
                }
                """)
            .write();

    BuildResult result =
        project.runner(CURRENT_GRADLE, "publishDocs", "-x", "verifyGlassBoxNoLeak").build();

    assertThat(result.getOutput())
        .contains("docs published")
        .doesNotContain("was excluded or disabled");
    assertThat(result.task(":verifyGlassBoxNoLeak")).isNull();
  }

  @Test
  void generatingAPomIsNoPublishingAndSchedulesNoVerification() {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("`maven-publish`")
            .build(
                """
                publishing {
                    publications { create<MavenPublication>("maven") { from(components["java"]) } }
                }
                """)
            .write();

    BuildResult plain =
        project.runner(CURRENT_GRADLE, "generatePomFileForMavenPublication", "--dry-run").build();
    BuildResult excluded =
        project
            .runner(
                CURRENT_GRADLE,
                "generatePomFileForMavenPublication",
                "-x",
                "verifyGlassBoxNoLeak",
                "--dry-run")
            .build();

    assertThat(plain.getOutput()).doesNotContain("verifyGlassBoxNoLeak");
    assertThat(excluded.getOutput()).doesNotContain("excluded or disabled");
  }

  @Test
  void aGeneratorSourceDirectoryTaskFeedsTheFingerprintAndTheTestsRun() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                val generateSources = tasks.register("generateSources") {
                    val out = layout.buildDirectory.dir("generated/java")
                    outputs.dir(out)
                    doLast {
                        val file = out.get().file("com/acme/shop/Generated.java").asFile
                        file.parentFile.mkdirs()
                        file.writeText("package com.acme.shop; public class Generated {}")
                    }
                }
                sourceSets.main { java.srcDir(generateSources) }
                """)
            .write();

    BuildResult first = project.runner(CURRENT_GRADLE, "test", "--configuration-cache").build();
    BuildResult second = project.runner(CURRENT_GRADLE, "test", "--configuration-cache").build();

    assertThat(first.task(":generateSources").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(first.task(":glassboxFingerprint").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(first.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(second.getOutput()).contains("Configuration cache entry reused");
  }

  @Test
  void generatedSourcesUnderACustomBuildDirectoryStayOutOfTheMarkerAndTheCopyIsFresh()
      throws IOException {
    // The writer must skip a generated root below the build's own directory exactly as the IDE
    // reader does, or every IDE run reports a fresh build as stale.
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                layout.buildDirectory.set(layout.projectDirectory.dir("out"))
                val generateSources = tasks.register("generateSources") {
                    val out = layout.buildDirectory.dir("generated/java")
                    outputs.dir(out)
                    doLast {
                        val file = out.get().file("com/acme/shop/Generated.java").asFile
                        file.parentFile.mkdirs()
                        file.writeText("package com.acme.shop; public class Generated {}")
                    }
                }
                sourceSets.main { java.srcDir(generateSources) }
                """)
            .write();

    project.runner(CURRENT_GRADLE, "glassboxClasses").build();

    assertThat(Files.readString(dir.resolve("out/glassbox/opened-classes.location")))
        .contains("file=src/main/java/com/acme/shop/PriceCalculator.java")
        .doesNotContain("generated");
    Path annotation = Path.of(System.getProperty("glassbox.annotationJar"));
    List<Path> classpath = List.of(dir.resolve("out/classes/java/main"), annotation);
    assertThat(OpenedCopies.testClasspath(dir, classpath).warning()).isNull();
  }

  @Test
  void aPublishingTaskRegisteredInALaterAfterEvaluateStillRunsTheLeakVerificationFirst() {
    // The plugin's own afterEvaluate (if it still used one) would run before this one, registered
    // later by the build script, and so never see this task; wiring the dependency lazily, read
    // when the task graph resolves it, must still catch it.
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                afterEvaluate {
                    tasks.register("artifactoryPublish") {
                        group = "publishing"
                    }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "artifactoryPublish", "--dry-run").build();

    assertThat(result.getOutput()).contains(":verifyGlassBoxNoLeak SKIPPED");
  }

  @Test
  void thePolicyNamesTheConfiguredSuitesTestSourceDirectories() throws IOException {
    String suite =
        """
        testing {
            suites {
                register<JvmTestSuite>("integrationTest") {
                    useJUnitJupiter("6.1.3")
                    dependencies { implementation(project()) }
                }
            }
        }

        glassbox {
            suites = listOf("test", "integrationTest")
        }
        """;
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("`java-test-fixtures`")
            .build(suite)
            .file(
                "src/testFixtures/java/com/acme/shop/Fixtures.java",
                """
                package com.acme.shop;
                public class Fixtures {}
                """)
            .write();

    project.runner(CURRENT_GRADLE, "glassboxPolicy").build();

    String policy = Files.readString(dir.resolve("build/glassbox/policy.json"));
    // Relative to the project, so the build cache stays relocatable; the IDEs resolve them.
    assertThat(policy)
        .contains("\"src/test/java\"")
        .contains("\"src/integrationTest/java\"")
        .doesNotContain("testFixtures")
        .doesNotContain(dir.toString().replace('\\', '/'));
  }

  @Test
  void anIdeImportGetsThePlainTestClasspathsARealBuildTheOpenedOnes() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                val testClasspath = tasks.named<JavaCompile>("compileTestJava").map { it.classpath }
                val runtimeClasspath = tasks.named<Test>("test").map { it.classpath }
                tasks.register("printClasspaths") {
                    dependsOn("compileTestJava")
                    val compile = testClasspath
                    val runtime = runtimeClasspath
                    doLast {
                        println("compile=" + compile.get().files.joinToString(";"))
                        println("runtime=" + runtime.get().files.joinToString(";"))
                    }
                }
                """)
            .write();

    // IntelliJ's import, which reads the classpaths without compiling: otherwise the IDE resolves
    // the tests against the compiled, opened copy and navigation from a test lands in a .class
    // file instead of the source.
    String ide =
        project
            .runner(
                CURRENT_GRADLE,
                "printClasspaths",
                // A test task in the graph of an import keeps its plain classpath too (without
                // compiled test classes it has no source and does not run).
                "test",
                "-x",
                "compileTestJava",
                "-Didea.sync.active=true")
            .build()
            .getOutput()
            // Windows prints the paths with backslashes.
            .replace('\\', '/');
    assertThat(ide)
        .contains("compile=")
        .contains("runtime=")
        .doesNotContain("glassbox/classes/main");

    String build =
        project
            .runner(CURRENT_GRADLE, "printClasspaths", "test")
            .build()
            .getOutput()
            .replace('\\', '/');
    assertThat(build).containsPattern("runtime=.*glassbox/classes/main");
  }

  @Test
  void rejectsAnInvalidConfiguration() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                glassbox {
                    severity("GB9999", "warn")
                    targets { deny("(broken") }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxPolicy").buildAndFail();

    assertThat(result.getOutput())
        .contains("Invalid glassbox configuration")
        .contains("unknown rule id \"GB9999\"")
        .contains("targets.deny: \"(broken\" is not a valid regular expression");
  }

  @Test
  void aResourceDirectoryThatIsAlsoTheSourceDirectoryKeepsTheSourcesInTheFingerprint()
      throws IOException {
    // Markup and mapper files next to the classes (Wicket, MyBatis): the Java directory is also a
    // resource directory, with the Java files excluded from the resources.
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                sourceSets {
                    main { resources { srcDir("src/main/java"); exclude("**/*.java") } }
                    test { resources { srcDir("src/test/java"); exclude("**/*.java") } }
                }
                """)
            .write();
    project.runner(CURRENT_GRADLE, "test").build();

    assertThat(Files.readString(dir.resolve("build/glassbox/opened-classes.location")))
        .contains("root=src/main/java")
        .contains("file=src/main/java/com/acme/shop/PriceCalculator.java");
    assertThat(Files.readString(dir.resolve("build/glassbox/policy.json")))
        .contains("src/test/java");

    Path source = dir.resolve("src/main/java/com/acme/shop/PriceCalculator.java");
    Files.writeString(source, Files.readString(source) + "\n// edited after the build\n");
    Path annotation = Path.of(System.getProperty("glassbox.annotationJar"));
    OpenedCopies.Result copies =
        OpenedCopies.testClasspath(
            dir, List.of(dir.resolve("build/classes/java/main"), annotation));

    assertThat(copies.warning()).contains("PriceCalculator.java changed since the last build");
  }

  @Test
  void anArchiveOfTheProjectOnItsOwnMainCompileClasspathDoesNotCloseACycle() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                // Generated client stubs, compiled and packed by this project, used by its main code.
                val stubs = sourceSets.create("stubs")
                val stubsJar = tasks.register<Jar>("stubsJar") {
                    archiveClassifier = "stubs"
                    from(stubs.output)
                }
                dependencies { implementation(files(stubsJar)) }
                """)
            .file(
                "src/stubs/java/com/acme/stubs/Stub.java",
                "package com.acme.stubs; public class Stub { public static int one() { return 1; } }\n")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test", "jar").build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":stubsJar").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void theMainSourceSetNamedAsASuiteIsReportedByGlassBox() {
    FixtureProject project =
        FixtureProject.in(dir).build("glassbox { suites = listOf(\"test\", \"main\") }").write();

    BuildResult result = project.runner(CURRENT_GRADLE, "check").buildAndFail();

    assertThat(result.getOutput())
        .doesNotContain("Task with name 'glassboxLibrariesMain' not found")
        .contains("GlassBox: suites")
        .contains("\"main\" is the main source set");
  }

  @Test
  void aSuiteThatIsNotASourceSetOfTheProjectIsIgnoredWithOneWarning() throws IOException {
    // A multi-project build sets the same suites for every subproject, also for one without an
    // integrationTest source set.
    FixtureProject project =
        FixtureProject.in(dir)
            .build("glassbox { suites = listOf(\"test\", \"integrationTest\") }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "check").build();

    String warning = "GlassBox: suite \"integrationTest\" is not a source set of project ':'";
    assertThat(result.getOutput().lines().filter(line -> line.contains(warning))).hasSize(1);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(Files.readString(dir.resolve("build/glassbox/policy.json")))
        .contains("\"src/test/java\"")
        .doesNotContain("integrationTest");
  }

  private static final String GB0602_BANNER = "[GB0602] leak verification is disabled";
  private static final String GB0212_BANNER = "[GB0212] the check that GlassBox's test API";

  @ParameterizedTest
  @ValueSource(strings = {"jar", "assemble", "build"})
  void aDisabledCheckIsAnnouncedOnceOnEveryBuildThatBuildsAnArchive(String task) {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                glassbox {
                    failOnLeak = false
                    allowGlassBoxInMain = true
                }
                tasks.register<Jar>("extraJar") {
                    archiveClassifier = "extra"
                    from(sourceSets["main"].output)
                }
                tasks.assemble { dependsOn("extraJar") }
                """)
            .write();

    // The second build reuses the configuration cache and finds every archive UP-TO-DATE.
    for (int build = 0; build < 2; build++) {
      String output =
          project.runner(CURRENT_GRADLE, task, "--configuration-cache").build().getOutput();

      assertThat(occurrences(output, GB0602_BANNER)).as(output).isEqualTo(1);
      assertThat(occurrences(output, GB0212_BANNER)).as(output).isEqualTo(1);
    }
  }

  @Test
  void publishingWithTheVerificationExcludedAndFailOnLeakOffWarnsOnce() {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("`maven-publish`")
            .build(
                """
                publishing {
                    publications { create<MavenPublication>("lib") { from(components["java"]) } }
                    repositories { maven { url = uri(layout.buildDirectory.dir("repo")) } }
                }
                glassbox { failOnLeak = false }
                """)
            .write();

    String output =
        project
            .runner(
                CURRENT_GRADLE, "publish", "-x", "verifyGlassBoxNoLeak", "--configuration-cache")
            .build()
            .getOutput();

    assertThat(occurrences(output, GB0602_BANNER)).as(output).isEqualTo(1);
  }

  private static int occurrences(String text, String part) {
    return text.split(java.util.regex.Pattern.quote(part), -1).length - 1;
  }
}
