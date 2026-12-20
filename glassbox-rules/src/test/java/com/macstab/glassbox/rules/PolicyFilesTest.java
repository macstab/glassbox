/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PolicyFilesTest {

  @Test
  void aProjectHasAPolicyOnlyOnceTheBuildWroteOne(@TempDir Path dir) throws Exception {
    Files.writeString(dir.resolve("build.gradle.kts"), "");
    Path source = dir.resolve("src/test/java/CalcTest.java");

    assertThat(PolicyFiles.exists(source)).isFalse();

    Path work = Files.createDirectories(dir.resolve("other/build/glassbox"));
    Files.writeString(dir.resolve("other/build.gradle.kts"), "");
    Files.writeString(work.resolve("policy.json"), "{}");
    assertThat(PolicyFiles.exists(dir.resolve("other/src/test/java/CalcTest.java"))).isTrue();
    assertThat(PolicyFiles.exists(source)).isFalse();
  }

  @Test
  void aRewrittenPolicyIsReadAgainAndABrokenOneIsNotCached(@TempDir Path dir) throws Exception {
    Path file = dir.resolve("policy.json");
    Files.writeString(file, "{\"testSourceRoots\": [\"/p/src/test/java\"]}");
    assertThat(PolicyFiles.read(file).testSourceRoots())
        .containsExactly(abs(dir, "/p/src/test/java"));

    Files.writeString(file, "{\"testSourceRoots\": [\"/p/src/it/java\", \"/p/src/test/java\"]}");
    Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 2000));
    assertThat(PolicyFiles.read(file).testSourceRoots()).hasSize(2);

    Files.writeString(file, "{ broken");
    Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 4000));
    assertThat(PolicyFiles.read(file).testSourceRoots()).isEmpty();

    Files.writeString(file, "{\"testSourceRoots\": [\"/p/src/test/java\"]}");
    Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 6000));
    assertThat(PolicyFiles.read(file).testSourceRoots())
        .containsExactly(abs(dir, "/p/src/test/java"));
  }

  @Test
  void aPolicyRewrittenWithTheSameSizeInTheSameTimestampTickIsReadAgain(@TempDir Path dir)
      throws Exception {
    Path file = dir.resolve("policy.json");
    FileTime tick = FileTime.fromMillis(System.currentTimeMillis());
    Files.writeString(file, "{\"testSourceRoots\": [\"/p/src/aaaa\"]}");
    Files.setLastModifiedTime(file, tick);
    assertThat(PolicyFiles.read(file).testSourceRoots()).containsExactly(abs(dir, "/p/src/aaaa"));

    Files.writeString(file, "{\"testSourceRoots\": [\"/p/src/bbbb\"]}");
    Files.setLastModifiedTime(file, tick);

    assertThat(PolicyFiles.read(file).testSourceRoots()).containsExactly(abs(dir, "/p/src/bbbb"));
  }

  @Test
  void theProjectVersionComesFromTheFileBesideThePolicyAndFallsBackToTheOldField(@TempDir Path dir)
      throws Exception {
    Path file = dir.resolve("policy.json");
    Files.writeString(file, "{\"format\": 1, \"projectVersion\": \"1.0.0\"}");
    assertThat(PolicyFiles.read(file).projectVersion()).isEqualTo("1.0.0");

    Path version = dir.resolve(PolicyFiles.VERSION_FILE);
    Files.writeString(version, "2.0.0-SNAPSHOT\n");
    assertThat(PolicyFiles.read(file).projectVersion()).isEqualTo("2.0.0-SNAPSHOT");

    Files.writeString(version, "2.0.0\n");
    Files.setLastModifiedTime(version, FileTime.fromMillis(System.currentTimeMillis() + 2000));
    assertThat(PolicyFiles.read(file).projectVersion()).isEqualTo("2.0.0");

    Files.writeString(version, "\n");
    Files.setLastModifiedTime(version, FileTime.fromMillis(System.currentTimeMillis() + 4000));
    assertThat(PolicyFiles.read(file).projectVersion()).isEqualTo("1.0.0");
  }

  @Test
  void aPolicyFromAnotherVersionAppliesItsKnownEntriesAndWarnsOncePerVersionOfTheFile(
      @TempDir Path dir) throws Exception {
    Path file = dir.resolve("policy.json");
    Files.writeString(file, "{\"severities\": {\"GB9999\": \"ERROR\", \"GB0301\": \"WARN\"}}");
    Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
    List<String> warnings =
        warningsDuring(() -> {
          assertThat(PolicyFiles.read(file).severities())
              .containsOnly(Map.entry(RuleId.GB0301, Severity.WARN));
          PolicyFiles.read(file);
        });

    assertThat(warnings).singleElement().asString().contains("GB9999", file.toString());
  }

  @Test
  void aPolicyWrittenJustNowIsReadAgainButItsWarningComesOncePerVersion(@TempDir Path dir)
      throws Exception {
    Path file = dir.resolve("policy.json");
    Files.writeString(file, "{\"severities\": {\"GB9999\": \"ERROR\"}}");
    Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));

    // Inside the racy window the file is parsed on every read, so only the stamp can tell that
    // this version was warned about already.
    List<String> warnings =
        warningsDuring(() -> {
          PolicyFiles.read(file);
          PolicyFiles.read(file);
          PolicyFiles.read(file);
        });

    assertThat(warnings).singleElement().asString().contains("GB9999");
  }

  @Test
  void theNearestPolicyCarriesTheVersionOfTheFileBesideIt(@TempDir Path dir) throws Exception {
    Path work = dir.resolve("app/build/glassbox");
    Files.createDirectories(work);
    Files.writeString(work.resolve("policy.json"), "{\"format\": 1}");
    Files.writeString(work.resolve(PolicyFiles.VERSION_FILE), "3.1.0-SNAPSHOT\n");
    Files.writeString(dir.resolve("app/build.gradle.kts"), "");
    Path source = dir.resolve("app/src/test/java/com/acme/CalcTest.java");

    assertThat(PolicyFiles.near(source).projectVersion()).isEqualTo("3.1.0-SNAPSHOT");
  }

  @Test
  void theNearestPolicyAboveAFileIsUsed(@TempDir Path dir) throws Exception {
    Path policy = dir.resolve("app/build/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(policy, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Path source = dir.resolve("app/src/test/java/a/ATest.java");

    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
    assertThat(PolicyFiles.near(dir.resolve("other/A.java"))).isEqualTo(Policy.defaults());
  }

  @Test
  void withinTheLookupWindowNearReusesThePolicyWithoutRereadingTheFile(@TempDir Path dir)
      throws Exception {
    Path policy = dir.resolve("app/build/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(policy, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Path source = dir.resolve("app/src/test/java/a/ATest.java");
    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));

    Files.writeString(policy, "{\"testSourceRoots\": [\"/app/src/it/java\"]}");
    Files.setLastModifiedTime(policy, FileTime.fromMillis(System.currentTimeMillis() + 2000));

    // Still within the two-second window: the rewrite is not picked up yet, so the file is not
    // stated again either (unlike PolicyFiles.read, called directly, every time).
    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
  }

  @Test
  void aPolicyTheFirstBuildWritesIsFoundWithoutARestart(@TempDir Path dir) throws Exception {
    Path source = dir.resolve("app/src/test/java/a/ATest.java");
    assertThat(PolicyFiles.near(source)).isEqualTo(Policy.defaults());

    Path policy = dir.resolve("app/build/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(policy, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Thread.sleep(2_100); // the lookup of a directory is reused for two seconds

    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
  }

  @Test
  void relativeTestRootsAreResolvedAgainstTheProjectOfThePolicy(@TempDir Path dir)
      throws Exception {
    Path policy = dir.resolve("app/target/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(policy, "{\"testSourceRoots\": [\"src/test/java\"]}");

    assertThat(PolicyFiles.read(policy).testSourceRoots())
        .containsExactly(dir.resolve("app/src/test/java").toString().replace('\\', '/'));
    assertThat(
            TestSources.isTest(
                dir.resolve("app/src/test/java/a/ATest.java").toString(),
                PolicyFiles.read(policy).testSourceRoots()))
        .isTrue();
  }

  @Test
  void aPolicyUnderACustomGradleBuildDirectoryIsFound(@TempDir Path dir) throws Exception {
    Path policy = dir.resolve("app/out/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(policy, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Path source = dir.resolve("app/src/test/java/a/ATest.java");

    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
  }

  @Test
  void aPolicyUnderACustomMavenBuildDirectoryIsFound(@TempDir Path dir) throws Exception {
    Path policy = dir.resolve("app/output/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(policy, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Path source = dir.resolve("app/src/test/java/a/ATest.java");

    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
  }

  @Test
  void theDefaultLocationIsPreferredOverACustomBuildDirectory(@TempDir Path dir) throws Exception {
    Path defaultPolicy = dir.resolve("app/build/glassbox/policy.json");
    Files.createDirectories(defaultPolicy.getParent());
    Files.writeString(defaultPolicy, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Path customPolicy = dir.resolve("app/out/glassbox/policy.json");
    Files.createDirectories(customPolicy.getParent());
    Files.writeString(customPolicy, "{\"testSourceRoots\": [\"/app/src/it/java\"]}");
    FileTime same = FileTime.fromMillis(System.currentTimeMillis() - 10_000);
    Files.setLastModifiedTime(defaultPolicy, same);
    Files.setLastModifiedTime(customPolicy, same);
    Path source = dir.resolve("app/src/test/java/a/ATest.java");

    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
  }

  @Test
  void aNewerPolicyOfACustomBuildDirectoryBeatsAnOldDefaultOneLeftOver(@TempDir Path dir)
      throws Exception {
    // layout.buildDirectory switched to "out"; the old build/ is still there.
    Path oldPolicy = dir.resolve("app/build/glassbox/policy.json");
    Files.createDirectories(oldPolicy.getParent());
    Files.writeString(oldPolicy, "{\"testSourceRoots\": [\"/app/src/old/java\"]}");
    Files.setLastModifiedTime(oldPolicy, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
    Path newPolicy = dir.resolve("app/out/glassbox/policy.json");
    Files.createDirectories(newPolicy.getParent());
    Files.writeString(newPolicy, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Path source = dir.resolve("app/src/test/java/a/ATest.java");

    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
  }

  @Test
  void theNewestOfSeveralCustomBuildDirectoriesIsUsed(@TempDir Path dir) throws Exception {
    Path older = dir.resolve("app/out/glassbox/policy.json");
    Files.createDirectories(older.getParent());
    Files.writeString(older, "{\"testSourceRoots\": [\"/app/src/it/java\"]}");

    Path newer = dir.resolve("app/dist/glassbox/policy.json");
    Files.createDirectories(newer.getParent());
    Files.writeString(newer, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Files.setLastModifiedTime(
        newer.getParent(), FileTime.fromMillis(System.currentTimeMillis() + 10_000));

    Path source = dir.resolve("app/src/test/java/a/ATest.java");

    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
  }

  @Test
  void theWalkStopsAtTheFirstAncestorWithABuildFile(@TempDir Path dir) throws Exception {
    Path project = dir.resolve("app");
    Files.createDirectories(project);
    Files.writeString(project.resolve("build.gradle"), "");

    // A custom work directory above the project's own build file: must never be found, the walk
    // must not reach it.
    Path outside = dir.resolve("custom/glassbox/policy.json");
    Files.createDirectories(outside.getParent());
    Files.writeString(outside, "{\"testSourceRoots\": [\"/outside/src/test/java\"]}");

    Path source = project.resolve("src/test/java/a/ATest.java");
    assertThat(PolicyFiles.near(source)).isEqualTo(Policy.defaults());
  }

  @Test
  void aVersionFileRewrittenWithTheSameSizeInTheSameTimestampTickIsReadAgain(@TempDir Path dir)
      throws Exception {
    Path file = dir.resolve("policy.json");
    Files.writeString(file, "{\"format\": 1}");
    Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
    Path version = dir.resolve(PolicyFiles.VERSION_FILE);
    FileTime tick = FileTime.fromMillis(System.currentTimeMillis());
    Files.writeString(version, "1.0.0");
    Files.setLastModifiedTime(version, tick);
    assertThat(PolicyFiles.read(file).projectVersion()).isEqualTo("1.0.0");

    Files.writeString(version, "2.0.0");
    Files.setLastModifiedTime(version, tick);

    assertThat(PolicyFiles.read(file).projectVersion()).isEqualTo("2.0.0");
  }

  @Test
  void aWorkDirectoryWithoutAPolicyIsPassedOver(@TempDir Path dir) throws Exception {
    Files.createDirectories(dir.resolve("app/build/glassbox"));
    Path customPolicy = dir.resolve("app/out/glassbox/policy.json");
    Files.createDirectories(customPolicy.getParent());
    Files.writeString(customPolicy, "{\"testSourceRoots\": [\"/app/src/test/java\"]}");
    Path source = dir.resolve("app/src/test/java/a/ATest.java");

    assertThat(PolicyFiles.near(source).testSourceRoots())
        .containsExactly(abs(dir, "/app/src/test/java"));
  }

  @Test
  void theFileSystemRootHasNoPolicy(@TempDir Path dir) {
    Path root = dir.toAbsolutePath().getRoot();

    assertThat(PolicyFiles.near(root)).isEqualTo(Policy.defaults());
    assertThat(PolicyFiles.exists(root)).isFalse();
  }

  @Test
  void aPolicyThatVanishedIsNeverTheNewest(@TempDir Path dir) {
    assertThat(PolicyFiles.modified(dir.resolve("gone/policy.json"))).isEqualTo(Long.MIN_VALUE + 1);
  }

  @Test
  void aPolicyWithoutAProjectTwoLevelsAboveKeepsItsTestRootsAsWritten(@TempDir Path dir)
      throws Exception {
    // Only another file system puts a policy this close to its root without writing to "/".
    try (FileSystem zip =
        FileSystems.newFileSystem(dir.resolve("work.zip"), Map.of("create", "true"))) {
      Path file = zip.getPath("/policy.json");
      Files.writeString(file, "{\"testSourceRoots\": [\"src/test/java\"]}");

      assertThat(PolicyFiles.read(file).testSourceRoots()).containsExactly("src/test/java");
    }
  }

  /**
   * An absolute path as the policy resolves it on this system: against the policy's directory, so
   * on Windows on the drive of {@code dir} ({@code C:/p/...}), whatever the working directory.
   */
  private static String abs(Path dir, String path) {
    return dir.toAbsolutePath().resolve(path).normalize().toString().replace('\\', '/');
  }

  private static List<String> warningsDuring(Runnable action) {
    Logger logger = Logger.getLogger(PolicyJson.class.getName());
    List<String> warnings = new ArrayList<>();
    Handler handler =
        new Handler() {
          @Override
          public void publish(LogRecord entry) {
            if (entry.getLevel() == Level.WARNING) {
              warnings.add(entry.getMessage());
            }
          }

          @Override
          public void flush() {}

          @Override
          public void close() {}
        };
    logger.addHandler(handler);
    try {
      action.run();
    } finally {
      logger.removeHandler(handler);
    }
    return warnings;
  }
}
