/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LibraryFingerprintTest {

  private static final byte[] POLICY = {1, 2, 3};

  @TempDir Path dir;

  @Test
  void theRecordSurvivesWritingAndReading() throws Exception {
    Path jar = Files.writeString(dir.resolve("client\t1.jar"), "jar");
    Path classes = Files.createDirectories(dir.resolve("classes/a"));
    Files.writeString(classes.resolve("A.class"), "a");
    LibraryFingerprint record = record(jar, dir.resolve("classes"));

    assertThat(LibraryFingerprint.read(record.write())).isEqualTo(record);
    assertThat(record.artifacts()).hasSize(2);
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
  void textInAnotherFormatOrBlankReadsAsNothing() {
    assertThat(LibraryFingerprint.read("")).isNull();
    assertThat(LibraryFingerprint.read("library-copies\nformat=3\n")).isNull();
    assertThat(LibraryFingerprint.read("library-copies")).isNull();
  }

  private LibraryFingerprint record(Path... originals) throws IOException {
    Files.createDirectories(dir.resolve("src/test/java"));
    return LibraryFingerprint.of(
        dir,
        LibraryFingerprint.testSources(
            dir, dir.resolve("build"), List.of(dir.resolve("src/test/java"))),
        POLICY,
        List.of(originals));
  }

  private java.util.Optional<String> stale(LibraryFingerprint record, List<Path> classpath) {
    return record.staleReason(dir, dir.resolve("build"), POLICY, classpath, new HashMap<>());
  }
}
