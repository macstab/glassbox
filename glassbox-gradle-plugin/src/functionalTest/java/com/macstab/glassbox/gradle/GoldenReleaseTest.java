/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.gradle.testkit.runner.GradleRunner;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Builds every Gradle example with and without GlassBox: the main, sources and javadoc jars must be
 * byte-identical. With GlassBox the tests must pass as well.
 */
@Execution(ExecutionMode.CONCURRENT)
class GoldenReleaseTest {

  @TempDir Path dir;

  @ParameterizedTest(name = "{0}")
  @ValueSource(
      strings = {"gradle-basic", "gradle-multimodule", "gradle-jpms", "gradle-glassboxfor"})
  void publishedArtifactsAreIdenticalWithAndWithoutGlassBox(String example) throws IOException {
    Path with = copy(example, dir.resolve("with"), true);
    Path without = copy(example, dir.resolve("without"), false);

    run(with, "build");
    run(without, "assemble");

    Map<String, byte[]> withJars = jars(with);
    Map<String, byte[]> withoutJars = jars(without);
    assertThat(withJars.keySet())
        .isEqualTo(withoutJars.keySet())
        .anyMatch(name -> name.endsWith("-sources.jar"))
        .anyMatch(name -> name.endsWith("-javadoc.jar"));
    withJars.forEach((name, bytes) -> assertThat(withoutJars.get(name)).as(name).isEqualTo(bytes));
  }

  private static void run(Path project, String task) {
    FixtureProject.buildConcurrently(
        GradleRunner.create()
            .withProjectDir(project.toFile())
            .withPluginClasspath()
            .withTestKitDir(Path.of(System.getProperty("glassbox.testKitDir")).toFile())
            .withArguments(task, "--stacktrace"));
  }

  private static Path copy(String example, Path target, boolean withGlassBox) throws IOException {
    Path source = Path.of(System.getProperty("glassbox.examplesDir"), example);
    String localRepo = Path.of(System.getProperty("glassbox.localRepo")).toUri().toString();
    try (Stream<Path> files = Files.walk(source)) {
      for (Path file : files.filter(Files::isRegularFile).toList()) {
        String relative = source.relativize(file).toString();
        String unixPath = relative.replace('\\', '/');
        // Build output and what an IDE or a wrapper run leaves in the example are not part of it.
        if (unixPath.startsWith("build/")
            || unixPath.contains("/build/")
            || unixPath.startsWith(".gradle/")
            || unixPath.startsWith(".idea/")
            || unixPath.contains("/.idea/")) {
          continue;
        }
        Path destination = target.resolve(relative);
        Files.createDirectories(destination.getParent());
        if (!relative.endsWith(".kts")) {
          // Copied as they are: only the build scripts are changed, and not every file is text.
          Files.copy(file, destination);
          continue;
        }
        String content = Files.readString(file);
        if (relative.endsWith("settings.gradle.kts")) {
          content =
              content
                  .replace("includeBuild(\"../..\")", "")
                  .replace(
                      "mavenCentral()",
                      "mavenCentral()\n        maven { url = uri(\"" + localRepo + "\") }");
        }
        if (relative.endsWith("build.gradle.kts")) {
          // The examples name the release; the build uses the libraries just published to
          // localRepo.
          content =
              content.replaceAll(
                  "(com\\.macstab\\.glassbox:glassbox-[a-z-]+:)[^\"]+\"",
                  "$1" + System.getProperty("glassbox.version") + "\"");
          if (!withGlassBox) {
            content = content.replace("id(\"com.macstab.glassbox\")", "");
          }
        }
        Files.writeString(destination, content);
      }
    }
    Files.writeString(target.resolve("gradle.properties"), FixtureProject.gradleProperties(21));
    return target;
  }

  private static Map<String, byte[]> jars(Path project) {
    Map<String, byte[]> result = new TreeMap<>();
    try (Stream<Path> files = Files.walk(project)) {
      for (Path jar :
          files
              .filter(path -> path.toString().endsWith(".jar"))
              .filter(path -> path.getParent().endsWith(Path.of("build", "libs")))
              .toList()) {
        result.put(project.relativize(jar).toString(), Files.readAllBytes(jar));
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return result;
  }

  static List<String> examples() {
    return List.of("gradle-basic", "gradle-multimodule", "gradle-jpms", "gradle-glassboxfor");
  }
}
