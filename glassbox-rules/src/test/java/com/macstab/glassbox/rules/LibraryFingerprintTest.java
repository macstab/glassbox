/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

class LibraryFingerprintTest {

  private static final byte[] POLICY = {1, 2, 3};

  @TempDir Path dir;

  @Test
  void theRecordSurvivesWritingAndReading() throws Exception {
    Path jar = Files.writeString(dir.resolve("client-1.jar"), "jar");
    Path classes = Files.createDirectories(dir.resolve("classes/a"));
    Files.writeString(classes.resolve("A.class"), "a");
    LibraryFingerprint record = record(jar, dir.resolve("classes"));

    assertThat(LibraryFingerprint.read(record.write())).isEqualTo(record);
    assertThat(record.artifacts()).hasSize(2);
  }

  @Test
  @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows file names cannot contain a tab")
  void anArtifactPathContainingATabSurvivesWritingAndReading() throws Exception {
    Path jar = Files.writeString(dir.resolve("client\t1.jar"), "jar");
    LibraryFingerprint record = record(jar);

    assertThat(LibraryFingerprint.read(record.write())).isEqualTo(record);
  }

  @Test
  void theDeclaringFilesAreRecordedWithTheirProjectPath() throws Exception {
    Files.createDirectories(dir.resolve("src/test/java/a"));
    Files.writeString(dir.resolve("src/test/java/a/CalcTest.java"), "x");
    Files.writeString(dir.resolve("src/test/java/a/PlainTest.java"), "x");
    LibraryFingerprint record =
        LibraryFingerprint.of(
            dir,
            LibraryFingerprint.testSources(
                dir, dir.resolve("build"), List.of(dir.resolve("src/test/java"))),
            POLICY,
            List.of(),
            List.of(new Declaration("a.CalcTest", "a.X", Map.of(), "a/CalcTest.java", 3)));

    assertThat(record.declaring()).containsExactly("src/test/java/a/CalcTest.java");
    assertThat(LibraryFingerprint.read(record.write())).isEqualTo(record);
  }

  @Test
  void aRecordWithoutTheDeclaringFormatReadsAsNothing() throws Exception {
    String old = record().write().replace("library-format=2\n", "");

    assertThat(LibraryFingerprint.read(old)).isNull();
  }

  @Test
  void aTestSourceThatIsNoJavaFileIsNotRecorded() throws Exception {
    Files.createDirectories(dir.resolve("src/test/java"));
    Files.writeString(dir.resolve("src/test/java/NotesTest.txt"), "x");
    Files.writeString(dir.resolve("src/test/java/FooTest.java"), "x");

    assertThat(record().sources().entries())
        .extracting(SourceFingerprint.Entry::path)
        .containsExactly("src/test/java/FooTest.java");
  }

  @Test
  void aClassDirectoryIsFreshUntilOneOfItsFilesChanges() throws Exception {
    Path classes = Files.createDirectories(dir.resolve("classes"));
    Files.writeString(classes.resolve("A.class"), "a");
    LibraryFingerprint record = record(classes);

    assertThat(stale(record, List.of(classes))).isEmpty();

    Files.writeString(classes.resolve("A.class"), "b");

    assertThat(stale(record, List.of(classes)))
        .hasValueSatisfying(r -> assertThat(r).contains("changed"));
  }

  @Test
  void aRemovedOriginalIsReported() throws Exception {
    Path jar = Files.writeString(dir.resolve("client.jar"), "jar");
    LibraryFingerprint record = record(jar);
    Files.delete(jar);

    assertThat(stale(record, List.of(jar)))
        .hasValueSatisfying(
            r -> assertThat(r).isEqualTo("client.jar was removed since the last build"));
  }

  @Test
  void aLibraryRecordedInTwoFormsIsFreshWithEitherOnTheClasspath() throws Exception {
    Path classes = Files.createDirectories(dir.resolve("sdk/classes"));
    Files.writeString(classes.resolve("A.class"), "a");
    Path jar = Files.writeString(dir.resolve("sdk/sdk.jar"), "jar");
    LibraryFingerprint record = record(classes, jar);

    assertThat(stale(record, List.of(jar))).isEmpty();
    assertThat(stale(record, List.of(classes))).isEmpty();
    assertThat(stale(record, List.of(dir.resolve("other.jar")))).isPresent();
  }

  @Test
  void aSameNamedLibraryWithOtherContentIsNotTheRecordedOne() throws Exception {
    Path recordedJar = file("old/sdk-1.0-SNAPSHOT.jar", "old");
    LibraryFingerprint record = record(recordedJar);
    Path newer = file("new/sdk-1.0-SNAPSHOT.jar", "newer");

    assertThat(stale(record, List.of(newer)))
        .hasValueSatisfying(r -> assertThat(r).contains("sdk-1.0-SNAPSHOT.jar"));
    // With the recorded one next to it the name is not unique: only the recorded path is replaced.
    assertThat(stale(record, List.of(recordedJar, newer))).isEmpty();
  }

  @Test
  void aSameNamedLibraryWithTheRecordedContentAtAnotherPathIsFresh() throws Exception {
    Path recordedJar = file("old/sdk.jar", "same");
    LibraryFingerprint record = record(recordedJar);
    Path elsewhere = file("ide/sdk.jar", "same");

    assertThat(stale(record, List.of(elsewhere))).isEmpty();
  }

  @Test
  void textInAnotherFormatOrBlankReadsAsNothing() {
    assertThat(LibraryFingerprint.read("")).isNull();
    assertThat(LibraryFingerprint.read("library-copies\nformat=3\n")).isNull();
    assertThat(LibraryFingerprint.read("library-copies")).isNull();
  }

  @Test
  void aDamagedArtifactLineReadsAsNothing() throws Exception {
    Path jar = file("client.jar", "jar");
    String damaged = record(jar).write().replaceAll("(artifact=client.jar\t)\\d+", "$1x7");

    assertThat(damaged).contains("\tx7\t");
    assertThat(LibraryFingerprint.read(damaged)).isNull();
  }

  private Path file(String relative, String content) throws IOException {
    Path file = dir.resolve(relative);
    Files.createDirectories(file.getParent());
    return Files.writeString(file, content);
  }

  private LibraryFingerprint record(Path... originals) throws IOException {
    Files.createDirectories(dir.resolve("src/test/java"));
    return LibraryFingerprint.of(
        dir,
        LibraryFingerprint.testSources(
            dir, dir.resolve("build"), List.of(dir.resolve("src/test/java"))),
        POLICY,
        List.of(originals),
        List.of());
  }

  private Optional<String> stale(LibraryFingerprint record, List<Path> classpath) {
    return record.staleReason(dir, dir.resolve("build"), POLICY, classpath, new HashMap<>());
  }
}
