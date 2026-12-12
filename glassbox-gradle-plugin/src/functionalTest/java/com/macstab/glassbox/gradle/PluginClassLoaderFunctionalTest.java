/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Sibling projects that load the plugin in different class loaders (a plugin set that differs, so
 * Gradle gives each project its own script class loader) must not share the build service that
 * records the archives built: a service registered under one name by one class loader is returned,
 * unchecked, to the other, whose own {@code ArchivesBuiltInThisBuild} class is a different type.
 */
class PluginClassLoaderFunctionalTest {

  @TempDir Path dir;

  private static String pluginJar() {
    Properties metadata = new Properties();
    try (InputStream in =
        PluginClassLoaderFunctionalTest.class
            .getClassLoader()
            .getResourceAsStream("plugin-under-test-metadata.properties")) {
      metadata.load(in);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return metadata.getProperty("implementation-classpath").replace('\\', '/');
  }

  private void project(String name, String classpath) throws IOException {
    Path module = dir.resolve(name);
    Files.createDirectories(module.resolve("src/main/java/com/acme/" + name));
    Files.writeString(
        module.resolve("src/main/java/com/acme/" + name + "/Thing.java"),
        "package com.acme." + name + "; public class Thing {}\n");
    Files.writeString(
        module.resolve("build.gradle.kts"),
        """
        buildscript {
            dependencies { classpath(files(%s)) }
        }
        apply(plugin = "java")
        apply(plugin = "com.macstab.glassbox")
        """
            .formatted(classpath));
  }

  @Test
  void siblingsWithDifferentPluginClassLoadersConfigureAndCheck() throws IOException {
    String plugin = "\"" + pluginJar() + "\"";
    String other = "\"" + System.getProperty("glassbox.annotationJar").replace('\\', '/') + "\"";
    Files.writeString(dir.resolve("settings.gradle.kts"), "include(\"a\", \"b\")\n");
    Files.writeString(dir.resolve("gradle.properties"), FixtureProject.gradleProperties(21));
    project("a", plugin + ", " + other);
    project("b", plugin);

    // No withPluginClasspath: that would load the plugin once, in the root's class loader, shared
    // by every project.
    BuildResult result =
        GradleRunner.create()
            .withProjectDir(dir.toFile())
            .withTestKitDir(Path.of(System.getProperty("glassbox.testKitDir")).toFile())
            .withArguments("check")
            .build();

    assertThat(result.task(":a:verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
    assertThat(result.task(":b:verifyGlassBoxNoLeak").getOutcome()).isEqualTo(TaskOutcome.SUCCESS);
  }
}
