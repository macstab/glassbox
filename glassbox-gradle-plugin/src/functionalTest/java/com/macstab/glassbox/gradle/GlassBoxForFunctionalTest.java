/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.OpenedCopies;

/**
 * {@code @GlassBoxFor} end to end: a test suite opens private members of a class in another project
 * of the build, uses them like any other member and runs against the opened copy.
 */
class GlassBoxForFunctionalTest {

  static final String CLIENT =
      """
      package com.acme.sdk;

      public class Client {
        private int retries = 3;
        private final String url;

        public Client(String url) { this.url = url; }

        private void reset() { retries = 0; }

        public int retries() { return retries; }

        private static final class Session {
          private final String id;
          private Session(String id) { this.id = id; }
        }
      }
      """;

  static final String CLIENT_TEST =
      """
      package com.acme.shop;

      import static org.junit.jupiter.api.Assertions.assertEquals;

      import com.acme.sdk.Client;
      import com.macstab.glassbox.api.GlassBoxFor;
      import org.junit.jupiter.api.Test;

      @GlassBoxFor(typeName = "com.acme.sdk.Client$Session", reason = "sessions are created by the server")
      class ClientTest {
        @GlassBoxFor(methods = "reset", fields = {"retries", "url"}, reason = "retry logic")
        Client client = new Client("http://localhost");

        @Test
        void callsAPrivateMethodAndReadsPrivateFields() {
          assertEquals(3, client.retries);
          client.reset();
          assertEquals(0, client.retries());
          assertEquals("http://localhost", client.url);
        }

        @Test
        void lambdasAndNestedClassesBelongToTheDeclaringClass() {
          Runnable reset = () -> client.reset();
          reset.run();
          assertEquals(0, new Nested().retries());
        }

        @Test
        void createsAPrivateNestedClass() {
          assertEquals("s-1", new Client.Session("s-1").id);
        }

        class Nested {
          int retries() { return client.retries; }
        }
      }
      """;

  static final String SUBCLASS_TEST =
      """
      package com.acme.shop;

      import static org.junit.jupiter.api.Assertions.assertEquals;

      import org.junit.jupiter.api.Test;

      class RetryClientTest extends ClientTest {
        @Test
        void subclassesOfTheDeclaringClassMayUseTheOpenedMembers() {
          client.retries = 7;
          assertEquals(7, client.retries());
        }
      }
      """;

  @TempDir Path dir;

  @Test
  void testsUseOpenedMembersOfAnotherProjectWhileItsJarStaysUnchanged() throws IOException {
    FixtureProject project = project().write();

    BuildResult result = project.runner(CURRENT_GRADLE, "build").build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":glassboxScanTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":glassboxLibrariesTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(
            Files.readString(
                dir.resolve("build/test-results/test/TEST-com.acme.shop.RetryClientTest.xml")))
        .contains("tests=\"4\"")
        .contains("failures=\"0\"");
    assertThat(Files.readString(dir.resolve("build/glassbox/reports/test-libraries.json")))
        .contains("com.acme.sdk.Client.reset()")
        .contains("com.acme.sdk.Client.Session")
        .contains("@GlassBoxFor in com.acme.shop.ClientTest")
        .contains("retry logic")
        .doesNotContain(dir.toString());
    // The sdk project and its jar are untouched.
    assertThat(result.getOutput()).doesNotContain("GB0304");
    BuildResult again = project.runner(CURRENT_GRADLE, "build").build();
    assertThat(again.task(":glassboxLibrariesTest").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(again.task(":test").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
  }

  @Test
  void aTestSourceExcludedFromTheCompilationStillRerunsTheScanThatSnapshotsIt() throws IOException {
    FixtureProject project =
        project()
            .build("sourceSets.test { java.exclude(\"**/Ignored.java\") }")
            .file("src/test/java/com/acme/shop/Ignored.java", "class Ignored {}\n")
            .write();
    Path snapshot = dir.resolve("build/glassbox/declarations/test.sources");
    project.runner(CURRENT_GRADLE, "glassboxScanTest").build();
    String before = Files.readString(snapshot);

    BuildResult unchanged = project.runner(CURRENT_GRADLE, "glassboxScanTest").build();

    assertThat(unchanged.task(":glassboxScanTest").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    // The IDE side walks every Java file of the roots, so the snapshot must follow every one.
    assertThat(before).contains("src/test/java/com/acme/shop/Ignored.java");

    Files.writeString(
        dir.resolve("src/test/java/com/acme/shop/Ignored.java"), "class Ignored { int x; }\n");
    BuildResult edited = project.runner(CURRENT_GRADLE, "glassboxScanTest").build();

    assertThat(edited.task(":glassboxScanTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(Files.readString(snapshot)).isNotEqualTo(before);
  }

  @Test
  void anIdeSwapsLibraryCopiesOnlyWhileTheyMatchTheTestSources() throws IOException {
    FixtureProject project = project().write();
    project.runner(CURRENT_GRADLE, "glassboxClasses", "glassboxLibrariesTest").build();
    Path replaced = dir.resolve("build/glassbox/libraries/test.replaced");
    String[] pair = Files.readAllLines(replaced).get(0).split("\t");
    Path original = Path.of(pair[0]);
    Path copy = Path.of(pair[1]);
    Path annotation = Path.of(System.getProperty("glassbox.annotationJar"));
    List<Path> classpath = List.of(original, annotation);

    OpenedCopies.Result fresh = OpenedCopies.testClasspath(dir, classpath);

    assertThat(fresh.warning()).isNull();
    assertThat(fresh.classpath()).contains(copy).doesNotContain(original);

    // The record names the test file that declares @GlassBoxFor: only a change to it, or a new
    // declaration elsewhere, makes the copies stale.
    assertThat(Files.readAllLines(dir.resolve("build/glassbox/libraries/test.fingerprint")))
        .contains("library-format=2", "declares=src/test/java/com/acme/shop/ClientTest.java");

    Path test = dir.resolve("src/test/java/com/acme/shop/ClientTest.java");
    Files.writeString(
        test,
        Files.readString(test)
            .replace("reason = \"retry logic\"", "reason = \"retry logic, reworded\""));
    OpenedCopies.Result stale = OpenedCopies.testClasspath(dir, classpath);

    assertThat(stale.classpath()).contains(original).doesNotContain(copy);
    assertThat(stale.warning())
        .contains("the library copies of " + dir)
        .contains("src/test/java/com/acme/shop/ClientTest.java changed since the last build")
        .contains("`./gradlew glassboxLibrariesTest`");

    project.runner(CURRENT_GRADLE, "glassboxLibrariesTest").build();
    OpenedCopies.Result rebuilt = OpenedCopies.testClasspath(dir, classpath);

    assertThat(rebuilt.warning()).isNull();
    assertThat(rebuilt.classpath()).contains(copy).doesNotContain(original);
  }

  @Test
  void theTestApiInsideAnArchiveFailsOnlyWhenThisBuildProducedIt() {
    FixtureProject project =
        project()
            .build(
                """
                tasks.register<Jar>("apiJar") {
                    archiveClassifier = "api"
                    from({
                        configurations.testRuntimeClasspath.get()
                            .filter { it.name.startsWith("glassbox-api") }
                            .map { zipTree(it) }
                    })
                }
                """)
            .write();
    project.runner(CURRENT_GRADLE, "apiJar").build();

    // A jar an earlier build left behind may be anything by now: only what this build produced is
    // held to GB0212.
    BuildResult leftOver = project.runner(CURRENT_GRADLE, "verifyGlassBoxNoLeak").build();

    assertThat(leftOver.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);

    BuildResult built =
        project.runner(CURRENT_GRADLE, "apiJar", "verifyGlassBoxNoLeak").buildAndFail();

    assertThat(built.getOutput()).contains("[GB0212]").contains("the artifact contains");
  }

  @Test
  void aZipPackingAnOpenedLibraryCopyFailsTheAggregateVerification() {
    FixtureProject project =
        project()
            .build(
                """
                tasks.register<Zip>("leakyLibraryZip") {
                    archiveClassifier = "leaky"
                    dependsOn("glassboxLibrariesTest")
                    from(layout.buildDirectory.dir("glassbox/libraries/test/opened"))
                }
                tasks.check { dependsOn("leakyLibraryZip") }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "check", "--continue").buildAndFail();

    // leakyLibraryZip packs a @GlassBoxFor library copy, not the main code. Its self-check
    // compares only against this project's own classes, but every opened class carries the
    // GlassBoxOpened marker, so it finds the copy on its own; the aggregate verifyGlassBoxNoLeak,
    // which also checks every library's opened classes, finds it too.
    assertThat(result.task(":leakyLibraryZip").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput()).contains("[GB0601]").contains("leaky.zip");
  }

  @Test
  void aLeakyZipLeftOverFromAnEarlierBuildStillFailsTheAggregateVerification() {
    FixtureProject project =
        project()
            .build(
                """
                tasks.register<Zip>("leakyLibraryZip") {
                    archiveClassifier = "leaky"
                    dependsOn("glassboxLibrariesTest")
                    from(layout.buildDirectory.dir("glassbox/libraries/test/opened"))
                }
                """)
            .write();

    // Built once, directly, in a build of its own: check never asks for it. Its self-check fails
    // that build, and the file stays on disk.
    project.runner(CURRENT_GRADLE, "leakyLibraryZip").buildAndFail();

    BuildResult result = project.runner(CURRENT_GRADLE, "check").buildAndFail();

    // leakyLibraryZip's task is not part of this build's graph at all, yet its file from the
    // earlier build is still on disk, and its task is still registered; verifyGlassBoxNoLeak
    // still finds and checks it, exactly as it would a leaking artifact kept around to publish.
    assertThat(result.task(":leakyLibraryZip")).isNull();
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput()).contains("[GB0601]").contains("leaky.zip");
  }

  @Test
  void aSuiteConfiguredAfterEagerTaskRealizationStillChecksItsLibraryCopies() {
    // tasks.all { } realizes verifyGlassBoxNoLeak before the glassbox block below sets the suites;
    // the library copies of integrationTest, the only suite declaring Other, must still be checked.
    FixtureProject project =
        project()
            .file(
                "sdk/src/main/java/com/acme/sdk/Other.java",
                """
                package com.acme.sdk;

                public class Other {
                  private int secret() { return 1; }
                }
                """)
            .file(
                "src/integrationTest/java/com/acme/shop/OtherIT.java",
                """
                package com.acme.shop;

                import com.acme.sdk.Other;
                import com.macstab.glassbox.api.GlassBoxFor;

                class OtherIT {
                  @GlassBoxFor(methods = "secret", reason = "exercised by the integration suite")
                  Other other = new Other();
                }
                """)
            .build(
                """
                tasks.all { }

                testing {
                    suites {
                        register<JvmTestSuite>("integrationTest") {
                            useJUnitJupiter("6.1.3")
                            dependencies {
                                implementation(project(":sdk"))
                                implementation("com.macstab.glassbox:glassbox-api:${property("glassbox.version")}")
                            }
                        }
                    }
                }

                glassbox {
                    suites = listOf("test", "integrationTest")
                }

                tasks.register<Zip>("leakyLibraryZip") {
                    archiveClassifier = "leaky"
                    dependsOn("glassboxLibrariesIntegrationTest")
                    from(layout.buildDirectory.dir("glassbox/libraries/integrationTest/opened"))
                }
                """)
            .write();

    BuildResult result =
        project
            .runner(CURRENT_GRADLE, "leakyLibraryZip", "verifyGlassBoxNoLeak", "--continue")
            .buildAndFail();

    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput()).contains("[GB0601]").contains("leaky.zip");
  }

  @Test
  void publishingALeakyLibraryZipArtifactFailsThePublish() {
    FixtureProject project =
        project()
            .plugins("`maven-publish`")
            .build(
                """
                tasks.register<Zip>("leakyLibraryZip") {
                    archiveClassifier = "leaky"
                    dependsOn("glassboxLibrariesTest")
                    from(layout.buildDirectory.dir("glassbox/libraries/test/opened"))
                }
                publishing {
                    publications {
                        create<MavenPublication>("maven") {
                            from(components["java"])
                            artifact(tasks.named("leakyLibraryZip"))
                        }
                    }
                    repositories { maven { url = uri(layout.buildDirectory.dir("repo")) } }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "publish", "--continue").buildAndFail();

    // leakyLibraryZip packs a library copy and its own self-check finds the marker; the
    // aggregate verifyGlassBoxNoLeak, ordered after it, finds it as well, before any publish
    // task of that publication can run.
    assertThat(result.task(":leakyLibraryZip").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.task(":verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput()).contains("[GB0601]").contains("leaky.zip");
    assertThat(result.taskPaths(TaskOutcome.SUCCESS))
        .noneMatch(path -> path.startsWith(":publish"));
  }

  @Test
  void otherTestClassesCannotUseMembersTheyDidNotDeclare() {
    FixtureProject project =
        project()
            .file(
                "src/test/java/com/acme/shop/OtherTest.java",
                """
                package com.acme.shop;

                class OtherTest {
                  int sneak(com.acme.sdk.Client client) {
                    return client.retries;
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "compileTestJava").buildAndFail();

    assertThat(result.getOutput())
        .contains("OtherTest.java:5: error: [GB0201] com.acme.sdk.Client.retries: is private;")
        .contains("com.acme.shop.OtherTest has no @GlassBoxFor for com.acme.sdk.Client")
        .contains("declared by com.acme.shop.ClientTest");
  }

  @Test
  void invalidDeclarationsFailBeforeTheTestsCompile() throws IOException {
    FixtureProject project =
        project()
            .file(
                "src/test/java/com/acme/shop/TypoTest.java",
                """
                package com.acme.shop;

                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;

                class TypoTest {
                  @GlassBoxFor(reason = "exercised by the test", methods = "rest") Client client;
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test").buildAndFail();

    assertThat(result.task(":glassboxLibrariesTest").getOutcome()).isEqualTo(TaskOutcome.FAILED);
    assertThat(result.getOutput())
        .contains(
            dir.toRealPath().resolve("src/test/java/com/acme/shop/TypoTest.java")
                + ":7: [GB0203] com.acme.shop.TypoTest: methods pattern \"rest\" matches nothing in Client")
        .contains("com/acme/shop/TypoTest.java:7");
    // A failed step leaves no record the IDE support could take for fresh copies.
    assertThat(dir.resolve("build/glassbox/libraries/test.fingerprint")).doesNotExist();
    assertThat(dir.resolve("build/glassbox/libraries/test.replaced")).doesNotExist();
  }

  @Test
  void aDeclarationProblemLoweredToAWarningIsLoggedAndTheLibrariesAreStillOpened() {
    FixtureProject project =
        project()
            .file(
                "src/test/java/com/acme/shop/TypoTest.java",
                """
                package com.acme.shop;

                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;

                class TypoTest {
                  @GlassBoxFor(reason = "exercised by the test", methods = "rest") Client client;
                }
                """)
            .build("glassbox { severity(\"GB0203\", \"warn\") }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "glassboxLibrariesTest").build();

    assertThat(result.task(":glassboxLibrariesTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput())
        .containsPattern("(?m)^GlassBox: .*\\[GB0203\\] com.acme.shop.TypoTest: methods pattern");
    assertThat(dir.resolve("build/glassbox/libraries/test.fingerprint")).exists();
  }

  @Test
  void theTestApiStaysInTestCode() {
    FixtureProject misused =
        project()
            .file(
                "src/main/java/com/acme/shop/Shop.java",
                """
                package com.acme.shop;

                public class Shop {
                  @com.macstab.glassbox.api.GlassBoxFor Object misplaced;
                }
                """)
            .build(
                "dependencies { implementation(\"com.macstab.glassbox:glassbox-api:"
                    + FixtureProject.VERSION
                    + "\") }")
            .write();

    BuildResult compile = misused.runner(CURRENT_GRADLE, "compileJava").buildAndFail();

    assertThat(compile.getOutput())
        .contains("Shop.java:4: error: [GB0212] com.macstab.glassbox.api.GlassBoxFor");
  }

  @Test
  void theTestApiOnTheMainRuntimeClasspathFailsTheVerification() {
    FixtureProject misused =
        project()
            .build(
                "dependencies { implementation(\"com.macstab.glassbox:glassbox-api:"
                    + FixtureProject.VERSION
                    + "\") }")
            .write();

    BuildResult verify = misused.runner(CURRENT_GRADLE, "verifyGlassBoxNoLeak").buildAndFail();

    assertThat(verify.getOutput())
        .contains("[GB0212]")
        .contains("glassbox-api is on the runtime classpath of the main code");
  }

  @Test
  void theEngineAsADependencyOfTheMainCodeFailsTheVerification() {
    FixtureProject misused =
        project()
            .build(
                "dependencies { implementation(\"com.macstab.glassbox:glassbox-core:"
                    + FixtureProject.VERSION
                    + "\") }")
            .write();

    BuildResult verify = misused.runner(CURRENT_GRADLE, "verifyGlassBoxNoLeak").buildAndFail();

    // glassbox-core brings glassbox-rules transitively: both are refused.
    assertThat(verify.getOutput())
        .contains("[GB0212]")
        .contains("glassbox-core is on the runtime classpath of the main code")
        .contains("glassbox-rules is on the runtime classpath of the main code")
        .contains("only glassbox-annotation belongs to the main code");
  }

  @Test
  void glassBoxInTheMainCodeCanBeAllowedExplicitlyAndThenWarns() {
    FixtureProject misused =
        project()
            .build(
                "dependencies { implementation(\"com.macstab.glassbox:glassbox-core:"
                    + FixtureProject.VERSION
                    + "\") }")
            .write();

    BuildResult byProperty =
        misused
            .runner(CURRENT_GRADLE, "verifyGlassBoxNoLeak", "-Pglassbox.allowGlassBoxInMain=true")
            .build();
    Map<String, String> environment = new HashMap<>(System.getenv());
    environment.put("GLASSBOX_ALLOW_GLASSBOX_IN_MAIN", "true");
    BuildResult byVariable =
        misused
            .runner(CURRENT_GRADLE, "verifyGlassBoxNoLeak", "--rerun-tasks")
            .withEnvironment(environment)
            .build();

    for (BuildResult result : List.of(byProperty, byVariable)) {
      assertThat(result.getOutput())
          .contains("[GB0212] the check that GlassBox's test API and engine stay out of the main")
          .contains("glassbox-core is on the runtime classpath of the main code");
    }
  }

  @Test
  void theDslFormAllowsTheTestApiInMainCodeAndTheJavacPluginOnlyWarns() {
    String localRepo = Path.of(System.getProperty("glassbox.localRepo")).toUri().toString();
    FixtureProject project =
        FixtureProject.in(dir)
            .settings("include(\"lib\")")
            .build(
                """
                glassbox { allowGlassBoxInMain = true }
                repositories { maven { url = uri("%s") } }
                dependencies {
                    implementation(project(":lib"))
                    implementation("com.macstab.glassbox:glassbox-api:${property("glassbox.version")}")
                }
                """
                    .formatted(localRepo))
            .file(
                "lib/build.gradle.kts",
                """
                plugins { `java-library` }
                java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
                """)
            .file(
                "lib/src/main/java/com/acme/lib/Widget.java",
                """
                package com.acme.lib;

                public class Widget {
                  private int value = 1;

                  int value() { return value; }
                }
                """)
            .file(
                "src/main/java/com/acme/shop/Shop.java",
                """
                package com.acme.shop;

                import com.acme.lib.Widget;
                import com.macstab.glassbox.api.GlassBoxFor;

                public class Shop {
                  @GlassBoxFor(reason = "exercised by the test", methods = "value") Widget widget = new Widget();
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "compileJava").build();

    assertThat(result.task(":compileJava").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.getOutput())
        .contains("warning: [GB0212] com.macstab.glassbox.api.GlassBoxFor");
  }

  @Test
  void openedLibraryCopiesOnlyReplaceTheirOriginalOnTheClasspathThatHadThem() {
    String localRepo = Path.of(System.getProperty("glassbox.localRepo")).toUri().toString();
    FixtureProject project =
        FixtureProject.in(dir)
            .settings("include(\"compileonly-lib\")\ninclude(\"runtimeonly-lib\")")
            .build(
                """
                repositories { maven { url = uri("%s") } }
                dependencies {
                    testImplementation("com.macstab.glassbox:glassbox-api:${property("glassbox.version")}")
                    testCompileOnly(project(":compileonly-lib"))
                    testRuntimeOnly(project(":runtimeonly-lib"))
                }
                tasks.register("printClasspaths") {
                    val compileCp = tasks.named<JavaCompile>("compileTestJava").map { it.classpath }
                    val testCp = tasks.named<Test>("test").map { it.classpath }
                    inputs.files(compileCp).withPropertyName("compileCp")
                    inputs.files(testCp).withPropertyName("testCp")
                    doLast {
                        fun hasClass(cp: FileCollection, name: String): Boolean =
                            cp.files.any { f ->
                                if (f.isDirectory) {
                                    f.walkTopDown().any { it.name == name }
                                } else if (f.name.endsWith(".jar")) {
                                    zipTree(f).files.any { it.name == name }
                                } else {
                                    false
                                }
                            }
                        println("COMPILE_HAS_COMPILEONLY=" + hasClass(compileCp.get(), "CompileOnlyLib.class"))
                        println("COMPILE_HAS_RUNTIMEONLY=" + hasClass(compileCp.get(), "RuntimeOnlyLib.class"))
                        println("TEST_HAS_COMPILEONLY=" + hasClass(testCp.get(), "CompileOnlyLib.class"))
                        println("TEST_HAS_RUNTIMEONLY=" + hasClass(testCp.get(), "RuntimeOnlyLib.class"))
                    }
                }
                """
                    .formatted(localRepo))
            .file(
                "compileonly-lib/build.gradle.kts",
                """
                plugins { `java-library` }
                java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
                """)
            .file(
                "compileonly-lib/src/main/java/com/acme/compileonly/CompileOnlyLib.java",
                """
                package com.acme.compileonly;

                public class CompileOnlyLib {
                  private void hidden() {}
                }
                """)
            .file(
                "runtimeonly-lib/build.gradle.kts",
                """
                plugins { `java-library` }
                java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
                """)
            .file(
                "runtimeonly-lib/src/main/java/com/acme/runtimeonly/RuntimeOnlyLib.java",
                """
                package com.acme.runtimeonly;

                public class RuntimeOnlyLib {
                  private void hidden() {}
                }
                """)
            .file(
                "src/test/java/com/acme/shop/CompileOnlyLibTest.java",
                """
                package com.acme.shop;

                import com.acme.compileonly.CompileOnlyLib;
                import com.macstab.glassbox.api.GlassBoxFor;

                class CompileOnlyLibTest {
                  @GlassBoxFor(reason = "exercised by the test", methods = "hidden") CompileOnlyLib lib = new CompileOnlyLib();
                }
                """)
            .file(
                "src/test/java/com/acme/shop/RuntimeOnlyLibTest.java",
                """
                package com.acme.shop;

                import com.macstab.glassbox.api.GlassBoxFor;

                // Not on the compile classpath: declared by type name, found only when the
                // task scans the runtime classpath.
                @GlassBoxFor(
                    typeName = "com.acme.runtimeonly.RuntimeOnlyLib",
                    methods = "hidden",
                    reason = "exercised by the test")
                class RuntimeOnlyLibTest {}
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "printClasspaths").build();

    assertThat(result.getOutput())
        .contains("COMPILE_HAS_COMPILEONLY=true")
        .contains("COMPILE_HAS_RUNTIMEONLY=false")
        .contains("TEST_HAS_COMPILEONLY=false")
        .contains("TEST_HAS_RUNTIMEONLY=true");
  }

  @Test
  void reusesTheConfigurationCache() {
    FixtureProject project = project().write();

    BuildResult first = project.runner(CURRENT_GRADLE, "test", "--configuration-cache").build();
    BuildResult second = project.runner(CURRENT_GRADLE, "test", "--configuration-cache").build();

    assertThat(first.getOutput()).contains("Configuration cache entry stored");
    assertThat(second.getOutput()).contains("Configuration cache entry reused");
    assertThat(second.task(":test").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
  }

  @Test
  void theAggregatedCoverageReportCoversTheOpenedClassesOfAnotherProject() throws IOException {
    FixtureProject project =
        project()
            .plugins("jacoco\n`jacoco-report-aggregation`")
            .build(
                """
                dependencies { jacocoAggregation(project(":sdk")) }
                tasks.withType<JacocoReport>().configureEach { reports { xml.required = true } }
                """)
            .write();

    project.runner(CURRENT_GRADLE, "test", "testCodeCoverageReport").build();

    String xml =
        Files.readString(
            dir.resolve("build/reports/jacoco/testCodeCoverageReport/testCodeCoverageReport.xml"));
    Matcher client =
        Pattern.compile("<class name=\"com/acme/sdk/Client\".*?</class>", Pattern.DOTALL)
            .matcher(xml);
    assertThat(client.find()).as("Client in the aggregated report").isTrue();
    assertThat(client.group())
        .containsPattern("<counter type=\"LINE\" missed=\"\\d+\" covered=\"[1-9]");
  }

  @Test
  void aJavaTestJointlyCompiledInTheGroovySourceDirectoryHasItsDeclarationRead() {
    String localRepo = Path.of(System.getProperty("glassbox.localRepo")).toUri().toString();
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("groovy")
            .settings("include(\"sdk\")")
            .build(
                """
                repositories { maven { url = uri("%s") } }
                dependencies {
                    testImplementation(project(":sdk"))
                    testImplementation("com.macstab.glassbox:glassbox-api:${property("glassbox.version")}")
                    testImplementation("org.apache.groovy:groovy:4.0.26")
                }
                """
                    .formatted(localRepo))
            .file(
                "sdk/build.gradle.kts",
                """
                plugins { `java-library` }
                java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
                """)
            .file("sdk/src/main/java/com/acme/sdk/Client.java", CLIENT)
            // A Java source of the Groovy source directory: groovyc compiles it jointly, with
            // javac.
            .file("src/test/groovy/com/acme/shop/ClientTest.java", CLIENT_TEST)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test").build();

    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  private FixtureProject project() {
    String localRepo = Path.of(System.getProperty("glassbox.localRepo")).toUri().toString();
    return FixtureProject.in(dir)
        .settings("include(\"sdk\")")
        .build(
            """
            repositories { maven { url = uri("%s") } }
            dependencies {
                testImplementation(project(":sdk"))
                testImplementation("com.macstab.glassbox:glassbox-api:${property("glassbox.version")}")
            }
            """
                .formatted(localRepo))
        .file(
            "sdk/build.gradle.kts",
            """
            plugins { `java-library` }
            java { toolchain { languageVersion = JavaLanguageVersion.of(17) } }
            """)
        .file("sdk/src/main/java/com/acme/sdk/Client.java", CLIENT)
        .file("src/test/java/com/acme/shop/ClientTest.java", CLIENT_TEST)
        .file("src/test/java/com/acme/shop/RetryClientTest.java", SUBCLASS_TEST);
  }
}
