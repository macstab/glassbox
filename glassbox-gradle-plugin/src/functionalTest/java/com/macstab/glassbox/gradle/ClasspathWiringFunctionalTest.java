/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static com.macstab.glassbox.gradle.FixtureProject.CURRENT_GRADLE;
import static org.assertj.core.api.Assertions.assertThat;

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
    String localRepo = Path.of(System.getProperty("glassbox.localRepo")).toUri().toString();
    FixtureProject project =
        FixtureProject.in(dir)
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
            .file(
                "src/test/java/com/acme/shop/ClientTest.java",
                GlassBoxForFunctionalTest.CLIENT_TEST)
            .write();

    BuildResult first = project.runner(CURRENT_GRADLE, "test").build();
    BuildResult moved = project.runner(CURRENT_GRADLE, "test", "-PsdkName=sdk2").build();

    assertThat(first.task(":glassboxLibrariesTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(moved.task(":glassboxLibrariesTest").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    // The tests ran on the copy of the moved jar (they fail with IllegalAccessError on the
    // original), and build() above already failed the test if they did not pass.
    assertThat(moved.task(":test").getOutcome()).isIn(TaskOutcome.SUCCESS, TaskOutcome.UP_TO_DATE);
  }
}
