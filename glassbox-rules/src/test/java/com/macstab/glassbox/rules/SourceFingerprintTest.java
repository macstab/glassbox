/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemLoopException;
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

import com.macstab.glassbox.rules.SourceFingerprint.Entry;
import com.macstab.glassbox.rules.SourceFingerprint.Fingerprint;
import com.macstab.glassbox.rules.SourceFingerprint.Marker;

class SourceFingerprintTest {

  private static final byte[] POLICY = "{\"format\":1}".getBytes(StandardCharsets.UTF_8);

  @TempDir Path dir;

  @Test
  void theSameFilesProduceTheSameFingerprint() throws Exception {
    Path project = project();

    Fingerprint first = SourceFingerprint.of(project, mainSources(project), POLICY);
    Fingerprint second = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(first).isEqualTo(second);
    assertThat(SourceFingerprint.staleReason(first, second)).isEmpty();
  }

  @Test
  void aChangedFileIsNamedAsTheReason() throws Exception {
    Path project = project();
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);

    Files.writeString(project.resolve("src/main/java/a/Calc.java"), "class Calc { int x; }");
    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(SourceFingerprint.staleReason(built, now))
        .contains("src/main/java/a/Calc.java changed since the last build");
  }

  @Test
  void anAddedFileIsNamedAsTheReason() throws Exception {
    Path project = project();
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);

    Files.writeString(project.resolve("src/main/java/a/Added.java"), "class Added {}");
    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(SourceFingerprint.staleReason(built, now))
        .contains("src/main/java/a/Added.java was added since the last build");
  }

  @Test
  void aRemovedFileIsNamedAsTheReason() throws Exception {
    Path project = project();
    Files.writeString(project.resolve("src/main/java/a/Gone.java"), "class Gone {}");
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);

    Files.delete(project.resolve("src/main/java/a/Gone.java"));
    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(SourceFingerprint.staleReason(built, now))
        .contains("src/main/java/a/Gone.java was removed since the last build");
  }

  @Test
  void aChangedPolicyIsStaleEvenWithUnchangedSources() throws Exception {
    Path project = project();
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);

    Fingerprint now =
        SourceFingerprint.of(
            project, mainSources(project), "{\"format\":2}".getBytes(StandardCharsets.UTF_8));

    assertThat(SourceFingerprint.staleReason(built, now))
        .contains("the GlassBox configuration or the project version changed since the last build");
  }

  @Test
  void onlyTheMtimeChangingIsNowFresh() throws Exception {
    // A build cache hit, or a plain checkout, restores a file with another build's modification
    // time: content, not timestamps, decides staleness.
    Path project = project();
    Path source = project.resolve("src/main/java/a/Calc.java");
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);

    Files.setLastModifiedTime(source, FileTime.fromMillis(System.currentTimeMillis() + 10_000));
    Fingerprint touched = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(SourceFingerprint.staleReason(built, touched)).isEmpty();
  }

  @Test
  void anOldMtimeWithDifferentContentIsStillStale() throws Exception {
    // rsync -a / cp -p style: the copy keeps the source's older mtime.
    Path project = project();
    Path source = project.resolve("src/main/java/a/Calc.java");
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);
    FileTime original = Files.getLastModifiedTime(source);

    Files.writeString(source, "class Calc { int longerContent; }");
    Files.setLastModifiedTime(source, FileTime.fromMillis(original.toMillis() - 60_000));
    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(SourceFingerprint.staleReason(built, now)).isPresent();
  }

  @Test
  void anEditWithTheSameMtimeIsStillStale() throws Exception {
    // A coarse timestamp file system can report the same mtime for a build and an edit a moment
    // later; the hash still tells them apart.
    Path project = project();
    Path source = project.resolve("src/main/java/a/Calc.java");
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);
    FileTime same = Files.getLastModifiedTime(source);

    Files.writeString(source, "class Calc { int edited; }");
    Files.setLastModifiedTime(source, same);
    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(SourceFingerprint.staleReason(built, now)).isPresent();
  }

  @Test
  void sameSizeAndMtimeButDifferentContentIsStillStale() throws Exception {
    // Same length, same timestamp: only the content hash tells the edit apart.
    Path project = project();
    Path source = project.resolve("src/main/java/a/Calc.java");
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);
    FileTime same = Files.getLastModifiedTime(source);

    Files.writeString(source, "class Xalc {}");
    Files.setLastModifiedTime(source, same);
    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(SourceFingerprint.staleReason(built, now)).isPresent();
  }

  @Test
  void aCachedHashIsNotReusedWhenContentChangesWithTheSameSizeAndMtime() throws Exception {
    // A hash cache keyed only by size and mtime (coarse-timestamp file system, two saves in one
    // tick, a tool that sets a fixed mtime) would wrongly trust a stale hash here.
    Path project = project();
    Path source = project.resolve("src/main/java/a/Calc.java");
    Map<Path, SourceFingerprint.CachedHash> cache = new HashMap<>();
    FileTime same = Files.getLastModifiedTime(source);
    SourceFingerprint.of(project, mainSources(project), POLICY, cache);

    Files.writeString(source, "class Xalc {}");
    Files.setLastModifiedTime(source, same);
    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY, cache);
    Fingerprint fresh =
        SourceFingerprint.of(project, mainSources(project), POLICY, new HashMap<>());

    assertThat(now).isEqualTo(fresh);
  }

  @Test
  void aFileAddedToARootThatDidNotExistAtTheLastBuildIsDetected() throws Exception {
    // OpenedCopies recomputes "current" using exactly the roots the marker recorded, so a root
    // that did not exist yet when the marker was written (src/main/kotlin, before the first
    // Kotlin class) must still be in built.roots(), or the new file below it is never checked.
    Path project = project();
    Path kotlin = project.resolve("src/main/kotlin");
    List<Path> configuredRoots = List.of(project.resolve("src/main/java"), kotlin);
    Fingerprint built = SourceFingerprint.of(project, configuredRoots, POLICY);

    Files.createDirectories(kotlin);
    Files.writeString(kotlin.resolve("Added.kt"), "class Added");
    Fingerprint now =
        SourceFingerprint.of(
            project, built.roots().stream().map(project::resolve).toList(), POLICY);

    assertThat(SourceFingerprint.staleReason(built, now))
        .contains("src/main/kotlin/Added.kt was added since the last build");
  }

  @Test
  void aDsStoreFileIsIgnoredLikeGlassboxClassesIgnoresIt() throws Exception {
    // .DS_Store is one of Gradle's own default excludes, so it is never a glassboxClasses input;
    // fingerprinting it anyway would flag a build as stale that a rebuild can never clear, since
    // the task that would rewrite the marker never reruns for it either.
    Path project = project();
    Files.writeString(project.resolve("src/main/java/a/.DS_Store"), "junk");
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);

    Files.writeString(project.resolve("src/main/java/a/.DS_Store"), "more junk");
    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(built.entries()).extracting(Entry::path).doesNotContain("src/main/java/a/.DS_Store");
    assertThat(SourceFingerprint.staleReason(built, now)).isEmpty();
  }

  @Test
  void aFileThatVanishesBetweenListingAndReadingIsSkippedNotFailed() throws Exception {
    // Stands in for a file the walk already listed as a regular file but that is gone by the time
    // it is processed: an IDE's safe-write temp file (*___jb_tmp___), or a plain deletion mid-walk.
    Path project = project();
    Path vanished = project.resolve("src/main/java/a/___jb_tmp___.java");

    Optional<Entry> entry = SourceFingerprint.fileEntry(project, vanished, new HashMap<>());

    assertThat(entry).isEmpty();
  }

  @Test
  void aGeneratedRootUnderTheBuildDirectoryIsIgnored() throws Exception {
    Path project = project();
    Path generated = project.resolve("build/generated/sources/annotationProcessor/java/main");
    Files.createDirectories(generated);
    Files.writeString(generated.resolve("Gen.java"), "class Gen {}");

    Fingerprint fingerprint =
        SourceFingerprint.of(project, List.of(project.resolve("src/main/java"), generated), POLICY);

    assertThat(fingerprint.roots()).containsExactly("src/main/java");
    assertThat(fingerprint.entries())
        .extracting(Entry::path)
        .doesNotContain("build/generated/sources/annotationProcessor/java/main/Gen.java");
  }

  @Test
  void writeAndReadRoundTripTheFingerprint() throws Exception {
    Path project = project();
    Fingerprint fingerprint = SourceFingerprint.of(project, mainSources(project), POLICY);

    String text = SourceFingerprint.write("build/glassbox/classes/main", fingerprint);
    Marker marker = SourceFingerprint.read(text);

    assertThat(marker.location()).isEqualTo("build/glassbox/classes/main");
    assertThat(marker.fingerprint()).isEqualTo(fingerprint);
  }

  @Test
  void aMarkerWithAMalformedFileSizeHasNoFingerprint() {
    Marker marker =
        SourceFingerprint.read("build/glassbox/classes/main\nformat=4\nfile=a.java\tabc\tdeadbeef");

    assertThat(marker.location()).isEqualTo("build/glassbox/classes/main");
    assertThat(marker.fingerprint()).isNull();
  }

  @Test
  void aMarkerWithOnlyALocationHasNoFingerprint() {
    Marker marker = SourceFingerprint.read("build/glassbox/classes/main");

    assertThat(marker.location()).isEqualTo("build/glassbox/classes/main");
    assertThat(marker.fingerprint()).isNull();
  }

  @Test
  void windowsStyleSeparatorsAreNormalized() {
    String text =
        "build\\glassbox\\classes\\main\n"
            + "format=4\n"
            + "root=src\\main\\java\n"
            + "policy=abc\n"
            + "file=src\\main\\java\\a\\Calc.java\t10\tabc123\n";

    Marker marker = SourceFingerprint.read(text);

    assertThat(marker.fingerprint().roots()).containsExactly("src/main/java");
    assertThat(marker.fingerprint().entries())
        .containsExactly(new Entry("src/main/java/a/Calc.java", 10, "abc123"));
  }

  @Test
  void anOldFormatThreeMarkerHasNoFingerprint() {
    // format=3 did not escape the path field, so bumping to format=4 (which does) must make an old
    // marker stale rather than misread: the usual "rebuild once" message, not a wrong entry.
    String text =
        "build\\glassbox\\classes\\main\n"
            + "format=3\n"
            + "root=src/main/java\n"
            + "policy=abc\n"
            + "file=src/main/java/a/Calc.java\t10\tabc123\n";

    Marker marker = SourceFingerprint.read(text);

    assertThat(marker.fingerprint()).isNull();
  }

  @Test
  @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Windows file names cannot contain a tab")
  void aPathContainingATabRoundTripsThroughTheMarker() throws Exception {
    // An unescaped tab in a file name would be mistaken for the field separator and break the
    // round trip, dropping the entry and making the opened classes stale forever.
    Path project = project();
    Files.writeString(project.resolve("src/main/java/a/Ca\tlc2.java"), "class X {}");
    Fingerprint fingerprint = SourceFingerprint.of(project, mainSources(project), POLICY);

    String text = SourceFingerprint.write("build/glassbox/classes/main", fingerprint);
    Marker marker = SourceFingerprint.read(text);

    assertThat(marker.fingerprint()).isEqualTo(fingerprint);
  }

  @Test
  void pathsWithAPercentSignOrALineBreakRoundTripThroughTheMarker() {
    Fingerprint fingerprint =
        new Fingerprint(
            List.of("src"),
            List.of(
                new Entry("src/100%/a\rb.java", 1, "h1"), new Entry("src/c\nd%09.java", 2, "h2")),
            "policy");

    Marker marker = SourceFingerprint.read(SourceFingerprint.write("loc", fingerprint));

    assertThat(marker.fingerprint()).isEqualTo(fingerprint);
  }

  @Test
  void pathsWithOnlyACarriageReturnOrALineFeedRoundTripThroughTheMarker() {
    Fingerprint fingerprint =
        new Fingerprint(
            List.of("src"),
            List.of(new Entry("src/a\rb.java", 1, "h1"), new Entry("src/c\nd.java", 2, "h2")),
            "policy");

    Marker marker = SourceFingerprint.read(SourceFingerprint.write("loc", fingerprint));

    assertThat(marker.fingerprint()).isEqualTo(fingerprint);
  }

  @Test
  void aFileLineWithoutThreeFieldsIsIgnored() {
    String text = "loc\nformat=4\npolicy=p\nfile=src/A.java\t1\nfile=src/B.java\t2\th2\n";

    assertThat(SourceFingerprint.read(text).fingerprint().entries())
        .containsExactly(new Entry("src/B.java", 2, "h2"));
  }

  @Test
  void aFileNamedLikeOnlyTheStartOfADefaultExcludeIsFingerprinted() throws Exception {
    Path project = project();
    Files.writeString(project.resolve("src/main/java/a/#Draft.java"), "class Draft {}");
    Files.writeString(project.resolve("src/main/java/a/#Draft.java#"), "autosave");

    assertThat(SourceFingerprint.of(project, mainSources(project), POLICY).entries())
        .extracting(Entry::path)
        .containsExactly("src/main/java/a/#Draft.java", "src/main/java/a/Calc.java");
  }

  @Test
  void aMissingPolicyFileDigestsAsNoBytes() throws Exception {
    assertThat(SourceFingerprint.policyBytes(dir.resolve("policy.json"))).isEmpty();
    assertThat(SourceFingerprint.policyBytes(Files.write(dir.resolve("policy.json"), POLICY)))
        .isEqualTo(POLICY);
  }

  @Test
  void theProjectVersionIsDigestedAfterThePolicyAndAMissingOneAddsNothing() throws Exception {
    Path policy = Files.write(dir.resolve("policy.json"), POLICY);
    Path version = dir.resolve(PolicyFiles.VERSION_FILE);
    assertThat(SourceFingerprint.policyBytes(policy, version)).isEqualTo(POLICY);
    Files.writeString(version, "");
    assertThat(SourceFingerprint.policyBytes(policy, version)).isEqualTo(POLICY);

    Files.writeString(version, "1.9.0\n");

    byte[] expected =
        (new String(POLICY, StandardCharsets.UTF_8) + "\0" + "1.9.0\n")
            .getBytes(StandardCharsets.UTF_8);
    assertThat(SourceFingerprint.policyBytes(policy, version)).isEqualTo(expected);
  }

  @Test
  void aPercentSignThatIsNoEscapeStaysLiteral() {
    String text =
        "loc\nformat=4\npolicy=p\n" + "file=src/a%zzb.java\t1\th1\n" + "file=src/tail%4\t2\th2\n";

    assertThat(SourceFingerprint.read(text).fingerprint().entries())
        .containsExactly(new Entry("src/a%zzb.java", 1, "h1"), new Entry("src/tail%4", 2, "h2"));
  }

  @Test
  void aFileRemovedFromTheMiddleIsNamedAsTheReason() {
    Entry a = new Entry("src/A.java", 1, "a");
    Entry b = new Entry("src/B.java", 1, "b");
    Entry c = new Entry("src/C.java", 1, "c");

    assertThat(
            SourceFingerprint.staleReason(
                new Fingerprint(List.of("src"), List.of(a, b, c), "p"),
                new Fingerprint(List.of("src"), List.of(a, c), "p")))
        .contains("src/B.java was removed since the last build");
  }

  @Test
  void anAbsoluteRootOutsideTheProjectIsRecordedRelativeToIt() throws Exception {
    Path project = project();
    Path shared = Files.createDirectories(dir.resolve("shared/java"));
    Files.writeString(shared.resolve("Shared.java"), "class Shared {}");

    Fingerprint fingerprint = SourceFingerprint.of(project, List.of(shared), POLICY);

    assertThat(fingerprint.roots()).containsExactly("../shared/java");
    assertThat(fingerprint.entries())
        .extracting(Entry::path)
        .containsExactly("../shared/java/Shared.java");
  }

  @Test
  void aRootOnAnotherRootOfTheFileSystemIsRecordedByItsAbsolutePath() throws Exception {
    Path project = project();
    Path other = null;
    for (Path root : FileSystems.getDefault().getRootDirectories()) {
      if (!root.equals(project.toAbsolutePath().getRoot())) {
        other = root.resolve("glassbox-no-such-sources");
      }
    }
    assumeTrue(other != null, "this file system has a single root (another drive is Windows only)");

    Fingerprint fingerprint = SourceFingerprint.of(project, List.of(other), POLICY);

    // Recorded with forward slashes on every platform, so the marker reads the same everywhere.
    assertThat(fingerprint.roots()).containsExactly(other.toString().replace('\\', '/'));
  }

  @Test
  void aRelativeRootIsRecordedByItsAbsolutePath() throws Exception {
    Path project = project();
    Path relativeRoot = Path.of("not-below-the-project");

    Fingerprint fingerprint = SourceFingerprint.of(project, List.of(relativeRoot), POLICY);

    assertThat(fingerprint.roots())
        .containsExactly(relativeRoot.toAbsolutePath().toString().replace('\\', '/'));
    assertThat(fingerprint.entries()).isEmpty();
  }

  @Test
  void aHashIsReusedForAnUnchangedFileOutsideTheRacyWindowAndRecomputedInsideIt() throws Exception {
    Path project = project();
    Path file = project.resolve("src/main/java/a/Calc.java");
    Files.setLastModifiedTime(file, FileTime.fromMillis(1_000_000L));
    Map<Path, SourceFingerprint.CachedHash> cache = new HashMap<>();
    long size = Files.size(file);
    String path = "src/main/java/a/Calc.java";

    // The hashed-at time is far after the modification time: the cached hash is trusted.
    cache.put(
        file.toAbsolutePath(),
        new SourceFingerprint.CachedHash(size, 1_000_000L, 1_000_000L + 60_000, "from-cache"));
    assertThat(SourceFingerprint.of(project, mainSources(project), POLICY, cache).entries())
        .containsExactly(new Entry(path, size, "from-cache"));

    // Hashed within two seconds of the modification time: a later save could have gone unnoticed.
    cache.put(
        file.toAbsolutePath(),
        new SourceFingerprint.CachedHash(size, 1_000_000L, 1_000_000L + 500, "racy"));
    assertThat(SourceFingerprint.of(project, mainSources(project), POLICY, cache).entries())
        .singleElement()
        .extracting(Entry::hash)
        .isNotEqualTo("racy");
  }

  @Test
  void aCachedHashOfAnotherSizeOrModificationTimeIsNotReused() throws Exception {
    Path project = project();
    Path file = project.resolve("src/main/java/a/Calc.java");
    Files.setLastModifiedTime(file, FileTime.fromMillis(1_000_000L));
    long size = Files.size(file);
    Map<Path, SourceFingerprint.CachedHash> cache = new HashMap<>();

    cache.put(
        file.toAbsolutePath(),
        new SourceFingerprint.CachedHash(size + 1, 1_000_000L, 1_000_000L + 60_000, "other size"));
    assertThat(SourceFingerprint.of(project, mainSources(project), POLICY, cache).entries())
        .singleElement()
        .extracting(Entry::hash)
        .isNotEqualTo("other size");

    cache.put(
        file.toAbsolutePath(),
        new SourceFingerprint.CachedHash(size, 999_000L, 1_000_000L + 60_000, "other time"));
    assertThat(SourceFingerprint.of(project, mainSources(project), POLICY, cache).entries())
        .singleElement()
        .extracting(Entry::hash)
        .isNotEqualTo("other time");
  }

  @Test
  void aPolicyFileThatCannotBeReadFailsInsteadOfDigestingNothing() throws Exception {
    Path policy = Files.write(dir.resolve("policy.json"), POLICY);

    withoutPermissions(
        policy,
        () ->
            assertThatThrownBy(() -> SourceFingerprint.policyBytes(policy))
                .isInstanceOf(UncheckedIOException.class)
                .hasCauseInstanceOf(AccessDeniedException.class));
  }

  @Test
  void aSourceRootThatCannotBeListedFailsTheFingerprint() throws Exception {
    Path project = project();
    Path root = project.resolve("src/main/java");

    withoutPermissions(
        root,
        () ->
            assertThatThrownBy(() -> SourceFingerprint.of(project, List.of(root), POLICY))
                .isInstanceOf(UncheckedIOException.class)
                .hasCauseInstanceOf(AccessDeniedException.class));
  }

  @Test
  void aSourceFileThatCannotBeReadFailsInsteadOfBeingSkippedLikeAVanishedOne() throws Exception {
    Path project = project();
    Path file = project.resolve("src/main/java/a/Calc.java");

    withoutPermissions(
        file,
        () ->
            assertThatThrownBy(() -> SourceFingerprint.fileEntry(project, file, new HashMap<>()))
                .isInstanceOf(UncheckedIOException.class)
                .hasCauseInstanceOf(AccessDeniedException.class));
  }

  @Test
  void aSymlinkedSourceRootIsFingerprintedThroughTheLink() throws Exception {
    Path project = project();
    Path shared = Files.createDirectories(dir.resolve("shared/java"));
    Files.writeString(shared.resolve("Shared.java"), "class Shared {}");
    Path link = project.resolve("src/linked");
    symlink(link, shared);

    Fingerprint fingerprint = SourceFingerprint.of(project, List.of(link), POLICY);

    assertThat(fingerprint.entries())
        .extracting(Entry::path)
        .containsExactly("src/linked/Shared.java");
  }

  @Test
  void aSymlinkedSubfolderOfARootIsFingerprintedThroughTheLink() throws Exception {
    Path project = project();
    Path shared = Files.createDirectories(dir.resolve("shared/pkg"));
    Files.writeString(shared.resolve("Shared.java"), "class Shared {}");
    symlink(project.resolve("src/main/java/linked"), shared);
    Fingerprint built = SourceFingerprint.of(project, mainSources(project), POLICY);
    Files.writeString(shared.resolve("Shared.java"), "class Shared { int edited; }");

    Fingerprint now = SourceFingerprint.of(project, mainSources(project), POLICY);

    assertThat(built.entries())
        .extracting(Entry::path)
        .contains("src/main/java/linked/Shared.java");
    assertThat(SourceFingerprint.staleReason(built, now))
        .contains("src/main/java/linked/Shared.java changed since the last build");
  }

  @Test
  void aSymlinkLoopMakesTheFingerprintFailInsteadOfRecordingAPartialTree() throws Exception {
    Path project = project();
    Path root = project.resolve("src/main/java");
    symlink(root.resolve("a/loop"), root);

    assertThatThrownBy(() -> SourceFingerprint.of(project, List.of(root), POLICY))
        .isInstanceOf(UncheckedIOException.class)
        .hasCauseInstanceOf(FileSystemLoopException.class);
  }

  @Test
  void aGeneratedRootBelowACustomBuildDirectoryIsNotFingerprinted() throws Exception {
    Path project = project();
    Path generated = project.resolve("out/generated-sources/annotations");
    Files.createDirectories(generated);
    Files.writeString(generated.resolve("Gen.java"), "class Gen {}");
    List<Path> roots = List.of(project.resolve("src/main/java"), generated);

    Fingerprint fingerprint = SourceFingerprint.of(project, project.resolve("out"), roots, POLICY);

    assertThat(fingerprint.roots()).containsExactly("src/main/java");
    assertThat(fingerprint.entries())
        .extracting(Entry::path)
        .containsExactly("src/main/java/a/Calc.java");
  }

  @Test
  void theDefaultBuildDirectoriesStayGeneratedWhateverTheCustomOneIs() throws Exception {
    Path project = project();
    Path custom = project.resolve("out");

    assertThat(SourceFingerprint.generated(project, custom, project.resolve("build/gen"))).isTrue();
    assertThat(SourceFingerprint.generated(project, custom, project.resolve("target/gen")))
        .isTrue();
    assertThat(SourceFingerprint.generated(project, custom, project.resolve("out/gen"))).isTrue();
    assertThat(SourceFingerprint.generated(project, custom, project.resolve("src/main/java")))
        .isFalse();
  }

  private static void symlink(Path link, Path target) throws Exception {
    try {
      Files.createDirectories(link.getParent());
      Files.createSymbolicLink(link, target);
    } catch (UnsupportedOperationException | IOException | SecurityException e) {
      assumeTrue(false, "symbolic links are not supported here: " + e);
    }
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

  private Path project() throws Exception {
    Path project = dir.resolve("app");
    Files.createDirectories(project.resolve("src/main/java/a"));
    Files.writeString(project.resolve("src/main/java/a/Calc.java"), "class Calc {}");
    return project;
  }

  private static List<Path> mainSources(Path project) {
    return List.of(project.resolve("src/main/java"));
  }
}
