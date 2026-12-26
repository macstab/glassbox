/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.SourceFingerprint.CachedHash;
import com.macstab.glassbox.rules.SourceFingerprint.Entry;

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

  @Test
  void aDeclarationBelowTheProjectDirectoryAsRootIsRecordedByItsName() throws Exception {
    Files.writeString(dir.resolve("CalcTest.java"), "x");
    LibraryFingerprint record =
        LibraryFingerprint.of(
            dir,
            LibraryFingerprint.testSources(dir, dir.resolve("build"), List.of(dir)),
            POLICY,
            List.of(),
            List.of(new Declaration("CalcTest", "a.X", Map.of(), "CalcTest.java", 3)));

    assertThat(record.declaring()).containsExactly("CalcTest.java");
  }

  @Test
  void anArtifactLineWithoutThreeFieldsIsIgnored() throws Exception {
    LibraryFingerprint record = record(file("client.jar", "jar"));

    assertThat(LibraryFingerprint.read(record.write() + "artifact=client.jar\t3\n"))
        .isEqualTo(record);
  }

  @Test
  void aSameNamedEntryThatIsNotOnDiskIsNotTheRecordedLibrary() throws Exception {
    LibraryFingerprint record = record(file("old/sdk.jar", "jar"));

    assertThat(stale(record, List.of(dir.resolve("ide/sdk.jar"))))
        .contains(
            "sdk.jar on the classpath of this run is not the library the copy was made from"
                + " (old/sdk.jar), a dependency version may have changed");
  }

  @Test
  void aSameNamedLibraryOfTheSameSizeWithOtherContentIsNotTheRecordedOne() throws Exception {
    LibraryFingerprint record = record(file("old/sdk.jar", "aaa"));

    assertThat(stale(record, List.of(file("ide/sdk.jar", "bbb"))))
        .hasValueSatisfying(r -> assertThat(r).startsWith("sdk.jar on the classpath"));
  }

  @Test
  void aDeclaringFileEditedToTheSameSizeIsReported() throws Exception {
    Path test = file("src/test/java/a/CalcTest.java", "x");
    LibraryFingerprint record =
        LibraryFingerprint.of(
            dir,
            LibraryFingerprint.testSources(
                dir, dir.resolve("build"), List.of(dir.resolve("src/test/java"))),
            POLICY,
            List.of(),
            List.of(new Declaration("a.CalcTest", "a.X", Map.of(), "a/CalcTest.java", 3)));
    Files.writeString(test, "y");

    assertThat(stale(record, List.of()))
        .contains("src/test/java/a/CalcTest.java changed since the last build");
  }

  @Test
  void aNewTestFileThatCannotBeReadMayDeclareSoItIsReported() throws Exception {
    LibraryFingerprint record = record();
    Path test = file("src/test/java/NewTest.java", "class NewTest {}");
    long old = System.currentTimeMillis() - 3_600_000;
    Files.setLastModifiedTime(test, FileTime.fromMillis(old));
    // Its hash is known from an earlier check, so only reading the content for the declaration
    // fails.
    Map<Path, CachedHash> cache = new HashMap<>();
    cache.put(test.toAbsolutePath(), new CachedHash(16, old, System.currentTimeMillis(), "h"));

    withoutPermissions(
        test,
        () ->
            assertThat(record.staleReason(dir, dir.resolve("build"), POLICY, List.of(), cache))
                .contains("src/test/java/NewTest.java was added since the last build"));
  }

  @Test
  void aClassDirectoryThatVanishedHasNoEntry() {
    assertThat(LibraryFingerprint.directory("gone", dir.resolve("gone"), new HashMap<>()))
        .isEmpty();
  }

  @Test
  void aClassDirectoryThatCannotBeListedFailsTheCheck() throws Exception {
    Path classes = Files.createDirectories(dir.resolve("classes"));

    withoutPermissions(
        classes,
        () ->
            assertThatThrownBy(
                    () -> LibraryFingerprint.directory("classes", classes, new HashMap<>()))
                .isInstanceOf(UncheckedIOException.class));
  }

  @Test
  void aClassFileThatVanishesDuringTheWalkIsLeftOut() throws Exception {
    Path classes = Files.createDirectories(dir.resolve("classes"));
    Files.writeString(classes.resolve("A.class"), "a");
    Optional<Entry> withoutB = LibraryFingerprint.directory("classes", classes, new HashMap<>());
    Path b = Files.writeString(classes.resolve("B.class"), "b");
    // The hash lookup is the last step before the file is read: deleting it there is the race.
    Map<Path, CachedHash> deletingB =
        new HashMap<>() {
          @Override
          public CachedHash get(Object key) {
            if (b.toAbsolutePath().equals(key)) {
              try {
                Files.delete(b);
              } catch (IOException e) {
                throw new UncheckedIOException(e);
              }
            }
            return super.get(key);
          }
        };

    assertThat(LibraryFingerprint.directory("classes", classes, deletingB)).isEqualTo(withoutB);
    assertThat(withoutB).hasValueSatisfying(entry -> assertThat(entry.size()).isEqualTo(1));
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

  /**
   * Runs the check with every permission of the path removed, skipping where that does not bind.
   */
  private static void withoutPermissions(Path path, Runnable check) throws Exception {
    assumeTrue(
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
        "no POSIX permissions on this file system");
    Set<PosixFilePermission> before = Files.getPosixFilePermissions(path);
    Files.setPosixFilePermissions(path, Set.of());
    try {
      assumeTrue(!Files.isReadable(path), "permissions do not bind this user (root?)");
      check.run();
    } finally {
      Files.setPosixFilePermissions(path, before);
    }
  }
}
