/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Which classpath entries, tasks and test tasks the wiring covers: a library that moves, source
 * sets that are not suites, test tasks that are not named like their source set.
 */
class ClasspathWiringFunctionalTest {

  @TempDir Path dir;

  @Test
  void aLibraryJarThatMovesGetsANewOpenedCopy() {
    FixtureProject project = sdkProject().write();

    BuildResult first = project.runner(CURRENT_GRADLE, "test").build();
    BuildResult moved = project.runner(CURRENT_GRADLE, "test", "-PsdkName=sdk2").build();

    assertThat(first.task(":glassboxLibrariesTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(moved.task(":glassboxLibrariesTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    // The tests ran on the copy of the moved jar (they fail with IllegalAccessError on the
    // original), and build() above already failed the test if they did not pass.
    assertThat(moved.task(":test").getOutcome()).isIn(TaskOutcome.SUCCESS, TaskOutcome.UP_TO_DATE);
  }

  @Test
  void sourceSetsThatAreNoSuiteScheduleNoGlassBoxTask() {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("`java-test-fixtures`")
            .build("sourceSets { create(\"extra\") }")
            .file(
                "src/testFixtures/java/com/acme/shop/Fixtures.java",
                "package com.acme.shop;\npublic class Fixtures {}\n")
            .file(
                "src/extra/java/com/acme/shop/Extra.java",
                "package com.acme.shop;\npublic class Extra {}\n")
            .write();

    for (String task : new String[] {"compileTestFixturesJava", "compileExtraJava"}) {
      BuildResult result = project.runner(CURRENT_GRADLE, task, "--dry-run").build();

      assertThat(result.getOutput())
          .contains(":" + task)
          .doesNotContain(":glassboxFingerprint")
          .doesNotContain(":glassboxClasses")
          .doesNotContain(":glassboxScan")
          .doesNotContain(":glassboxLibraries");
    }
  }

  @Test
  void aReplacedAnnotationProcessorPathFailsWithAGlassBoxMessage() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                "tasks.named<JavaCompile>(\"compileJava\") {"
                    + " options.annotationProcessorPath = configurations.annotationProcessor.get() }")
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "compileJava").buildAndFail();

    assertThat(result.getOutput())
        .contains("GlassBox: the annotation processor path of compileJava")
        .contains("annotationProcessor configuration")
        .doesNotContain("plug-in not found");
  }

  @Test
  void aTestTaskNotNamedLikeItsSourceSetUsesTheOpenedClasses() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                tasks.register<Test>("testAgain") {
                    testClassesDirs = sourceSets.test.get().output.classesDirs
                    classpath = sourceSets.test.get().runtimeClasspath
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "testAgain").build();

    assertThat(result.task(":testAgain").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void anotherTargetOfAJvmTestSuiteUsesTheOpenedClasses() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                testing.suites.named<JvmTestSuite>("test") {
                    targets.register("onJdk21") {
                        testTask.configure {
                            javaLauncher = javaToolchains.launcherFor {
                                languageVersion = JavaLanguageVersion.of(21)
                            }
                        }
                    }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "onJdk21").build();

    assertThat(result.task(":onJdk21").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aJvmTestSuiteThatGetsTheMainJarStillSeesTheMainResources() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                testing {
                    suites {
                        register<JvmTestSuite>("integrationTest") {
                            useJUnitJupiter("6.1.3")
                            dependencies { implementation(project()) }
                        }
                    }
                }
                glassbox { suites = listOf("test", "integrationTest") }
                """)
            .file("src/main/resources/app.properties", "greeting=hello\n")
            .file(
                "src/integrationTest/java/com/acme/shop/it/ResourceIT.java",
                """
                package com.acme.shop.it;
                import static org.junit.jupiter.api.Assertions.assertNotNull;
                import com.acme.shop.PriceCalculator;
                import org.junit.jupiter.api.Test;
                class ResourceIT {
                  @Test void mainResourceIsOnTheClasspath() {
                    assertNotNull(PriceCalculator.class.getResourceAsStream("/app.properties"));
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "integrationTest").build();

    assertThat(result.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aClassDirectoryAddedStraightToTheTestCompileTaskStaysOnItsClasspath() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                val helpers = sourceSets.create("helpers")
                tasks.named<JavaCompile>("compileTestJava") { classpath += helpers.output }
                tasks.named<Test>("test") { classpath += helpers.output }
                """)
            .file(
                "src/helpers/java/com/acme/shop/Helper.java",
                "package com.acme.shop;\npublic class Helper { public static int one() { return 1; } }\n")
            .file(
                "src/test/java/com/acme/shop/HelperTest.java",
                """
                package com.acme.shop;
                import static org.junit.jupiter.api.Assertions.assertEquals;
                import org.junit.jupiter.api.Test;
                class HelperTest {
                  @Test void helperIsCompiledAgainst() { assertEquals(1, Helper.one()); }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test").build();

    assertThat(result.task(":compileTestJava").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aJavaTestCanUseAKotlinTestHelperTheKotlinPluginPutsOnTheCompileClasspath()
      throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .plugins("kotlin(\"jvm\") version \"2.4.21\"")
            .build("")
            .file(
                "src/test/kotlin/com/acme/shop/Helper.kt",
                "package com.acme.shop\nobject Helper { @JvmStatic fun one() = 1 }\n")
            .file(
                "src/test/java/com/acme/shop/HelperTest.java",
                """
                package com.acme.shop;
                import static org.junit.jupiter.api.Assertions.assertEquals;
                import org.junit.jupiter.api.Test;
                class HelperTest {
                  @Test void kotlinHelperIsCompiledAgainst() { assertEquals(1, Helper.one()); }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test").build();

    assertThat(result.task(":compileTestJava").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    // The Kotlin directory is a test source root too: the plugin adds it as a source directory set.
    assertThat(Files.readString(dir.resolve("build/glassbox/policy.json")))
        .contains("src/test/kotlin");
  }

  @Test
  void aSuiteRunBuildsTheResourcesOnItsClasspathFirst() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build("")
            .file("src/main/resources/app.properties", "greeting=hello\n")
            .file("src/test/resources/fixture.properties", "case=one\n")
            .file(
                "src/test/java/com/acme/shop/ResourceTest.java",
                """
                package com.acme.shop;
                import static org.junit.jupiter.api.Assertions.assertNotNull;
                import org.junit.jupiter.api.Test;
                class ResourceTest {
                  @Test void bothResourcesAreOnTheClasspath() {
                    assertNotNull(ResourceTest.class.getResourceAsStream("/app.properties"));
                    assertNotNull(ResourceTest.class.getResourceAsStream("/fixture.properties"));
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "test").build();

    assertThat(result.task(":processResources").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":processTestResources").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":test").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aClassOfTheSuiteWithTheNameOfAMainClassStillWinsAtRuntime() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                testing {
                    suites {
                        register<JvmTestSuite>("integrationTest") {
                            useJUnitJupiter("6.1.3")
                            dependencies { implementation(project()) }
                        }
                    }
                }
                glassbox { suites = listOf("test", "integrationTest") }
                """)
            .file(
                "src/main/java/com/acme/shop/Origin.java",
                """
                package com.acme.shop;
                public class Origin { public static String name() { return "main"; } }
                """)
            .file(
                "src/integrationTest/java/com/acme/shop/Origin.java",
                """
                package com.acme.shop;
                public class Origin { public static String name() { return "suite"; } }
                """)
            .file(
                "src/integrationTest/java/com/acme/shop/it/OriginIT.java",
                """
                package com.acme.shop.it;
                import static org.junit.jupiter.api.Assertions.assertEquals;
                import com.acme.shop.Origin;
                import org.junit.jupiter.api.Test;
                class OriginIT {
                  @Test void theSuiteComesBeforeTheMainOutput() {
                    assertEquals("suite", Origin.name());
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "integrationTest").build();

    assertThat(result.task(":integrationTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void aSuiteWithoutTheMainOutputGetsNoOpenedClasses() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build(
                """
                testing {
                    suites {
                        register<JvmTestSuite>("isolatedTest") {
                            useJUnitJupiter("6.1.3")
                        }
                    }
                }
                glassbox { suites = listOf("test", "isolatedTest") }
                """)
            .file(
                "src/isolatedTest/java/com/acme/shop/it/IsolationIT.java",
                """
                package com.acme.shop.it;
                import static org.junit.jupiter.api.Assertions.assertThrows;
                import org.junit.jupiter.api.Test;
                class IsolationIT {
                  @Test void theMainClassesAreNotOnTheClasspath() {
                    assertThrows(
                        ClassNotFoundException.class,
                        () -> Class.forName("com.acme.shop.PriceCalculator"));
                  }
                }
                """)
            .write();

    BuildResult result = project.runner(CURRENT_GRADLE, "isolatedTest").build();

    assertThat(result.task(":isolatedTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  @Test
  void theMainReportNamesSourceFilesRelativeToTheProject() throws IOException {
    FixtureProject project =
        FixtureProject.in(dir)
            .build("glassbox { requiredAttributes.add(\"until\"); severity(\"GB0113\", \"warn\") }")
            .write();

    project.runner(CURRENT_GRADLE, "glassboxClasses").build();

    assertThat(Files.readString(dir.resolve("build/glassbox/reports/main.json")))
        .contains("GB0113")
        .contains("src/main/java/com/acme/shop/PriceCalculator.java")
        .doesNotContain(dir.toString());
  }

  @Test
  void aFindingOfTheMainClassesAtSeverityInfoIsOnlyLoggedAtInfoLevel() {
    FixtureProject project =
        FixtureProject.in(dir)
            .build("glassbox { requiredAttributes.add(\"until\"); severity(\"GB0113\", \"info\") }")
            .write();

    BuildResult quiet = project.runner(CURRENT_GRADLE, "glassboxClasses").build();
    BuildResult info =
        project.runner(CURRENT_GRADLE, "glassboxClasses", "--info", "--rerun").build();

    assertThat(quiet.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(quiet.getOutput()).doesNotContain("GlassBox: GB0113");
    assertThat(info.getOutput()).containsPattern("(?m)^GlassBox: .*GB0113");
  }

  @Test
  void aCachedMainReportStillNamesTheFilesOfTheRelocatedProject() throws IOException {
    Path cache = dir.resolve("shared-cache");
    String settings =
        "buildCache { local { directory = file(\""
            + cache.toString().replace('\\', '/')
            + "\") } }";
    String build = "glassbox { requiredAttributes.add(\"until\"); severity(\"GB0113\", \"warn\") }";
    FixtureProject first = FixtureProject.in(dir.resolve("first")).settings(settings).build(build);
    FixtureProject second =
        FixtureProject.in(dir.resolve("second")).settings(settings).build(build);
    first.write().runner(CURRENT_GRADLE, "glassboxClasses", "--build-cache").build();

    BuildResult relocated =
        second.write().runner(CURRENT_GRADLE, "glassboxClasses", "--build-cache").build();

    assertThat(relocated.task(":glassboxClasses").getOutcome()).isEqualTo(TaskOutcome.FROM_CACHE);
    assertThat(Files.readString(dir.resolve("second/build/glassbox/reports/main.json")))
        .contains("src/main/java/com/acme/shop/PriceCalculator.java")
        .doesNotContain(dir.resolve("first").toString());
  }

  @Test
  void theScanReadsTheSourcesInTheEncodingOfTheCompilation() throws IOException {
    FixtureProject project =
        sdkProject()
            .build("tasks.withType<JavaCompile> { options.encoding = \"ISO-8859-1\" }")
            .write();
    Files.write(
        dir.resolve("src/test/java/com/acme/shop/ClientTest.java"),
        GlassBoxForFunctionalTest.CLIENT_TEST
            .replace("retry logic", "f\u00fcr den Retry")
            .getBytes(StandardCharsets.ISO_8859_1));

    project.runner(CURRENT_GRADLE, "glassboxLibrariesTest").build();

    assertThat(Files.readString(dir.resolve("build/glassbox/reports/test-libraries.json")))
        .contains("f\u00fcr den Retry");
  }

  @Test
  void theScanFollowsTheSourceLevelOfTheCompilation() {
    FixtureProject project =
        sdkProject()
            .toolchain(21)
            .build(
                "tasks.withType<JavaCompile> { options.release ="
                    + " providers.gradleProperty(\"level\").map { it.toInt() }.getOrElse(17) }")
            .write();

    BuildResult first = project.runner(CURRENT_GRADLE, "glassboxScanTest").build();
    BuildResult again = project.runner(CURRENT_GRADLE, "glassboxScanTest").build();
    BuildResult raised = project.runner(CURRENT_GRADLE, "glassboxScanTest", "-Plevel=21").build();

    assertThat(first.task(":glassboxScanTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(again.task(":glassboxScanTest").getOutcome()).isEqualTo(TaskOutcome.UP_TO_DATE);
    assertThat(raised.task(":glassboxScanTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }

  /** A suite that opens a class of another project of the build; the sdk's name is configurable. */
  private FixtureProject sdkProject() {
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
            base.archivesName = providers.gradleProperty("sdkName").getOrElse("sdk")
            """)
        .file("sdk/src/main/java/com/acme/sdk/Client.java", GlassBoxForFunctionalTest.CLIENT)
        .file("src/test/java/com/acme/shop/ClientTest.java", GlassBoxForFunctionalTest.CLIENT_TEST);
  }
}
