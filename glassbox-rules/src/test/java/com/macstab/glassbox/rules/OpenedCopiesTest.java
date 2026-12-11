/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.SourceFingerprint.Fingerprint;

class OpenedCopiesTest {

  private static final byte[] POLICY = "{\"format\":1}".getBytes(StandardCharsets.UTF_8);

  @TempDir Path dir;

  @Test
  void aProjectWithoutGlassBoxKeepsItsClasspath() throws Exception {
    Path project = gradleProject();
    List<Path> classpath = List.of(project.resolve("bin/main"), dir.resolve("other.jar"));

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath);

    assertThat(result.classpath()).isEqualTo(classpath);
    assertThat(result.warning()).isNull();
  }

  @Test
  void theOpenedClassesGoFirst() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    List<Path> classpath = classpath(project.resolve("bin/main"), project.resolve("bin/test"));

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath);

    assertThat(result.classpath())
        .containsExactly(
            opened, project.resolve("bin/main"), project.resolve("bin/test"), annotation());
    assertThat(result.warning()).isNull();
  }

  @Test
  void anOpenedDirectoryAlreadyOnTheClasspathIsMovedToTheFront() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "target/glassbox-classes");
    List<Path> classpath = classpath(project.resolve("target/classes"), opened);

    assertThat(OpenedCopies.testClasspath(project, classpath).classpath())
        .containsExactly(opened, project.resolve("target/classes"), annotation());
  }

  @Test
  void missingOpenedClassesAskForAGradleBuild() throws Exception {
    Path project = gradleProject();
    List<Path> classpath = classpath();

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath);

    assertThat(result.classpath()).isEqualTo(classpath);
    assertThat(result.warning())
        .startsWith("GlassBox: the opened classes of " + project + " are missing")
        .contains("`./gradlew glassboxClasses`")
        .contains("run the tests through Gradle");
  }

  @Test
  void missingOpenedClassesAskForAMavenBuildInAMavenProject() throws Exception {
    Path project = mavenProject();

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.warning())
        .contains("are missing")
        .contains("`mvn process-classes`")
        .contains("run the tests through Maven");
  }

  @Test
  void anEmptyOpenedDirectoryCountsAsMissing() throws Exception {
    Path project = gradleProject();
    Files.createDirectories(project.resolve("build/glassbox/classes/main"));

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning()).contains("are missing");
  }

  @Test
  void aMarkerWithoutAFingerprintIsAlwaysStale() throws Exception {
    // A marker from before this check existed: location only, no "format=2" line.
    Path project = gradleProject();
    Path opened = project.resolve("build/glassbox/classes/main");
    Files.createDirectories(opened.resolve("a"));
    Files.writeString(opened.resolve("a/Calc.class"), "class");
    Path workDir = project.resolve("build/glassbox");
    Files.createDirectories(workDir);
    Files.writeString(workDir.resolve("opened-classes.location"), "build/glassbox/classes/main");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.classpath()).isEqualTo(classpath());
    assertThat(result.warning())
        .contains("without a fingerprint")
        .contains("`./gradlew glassboxClasses --rerun`");
  }

  @Test
  void aCommentOnlyEditAfterARebuildIsFresh() throws Exception {
    Path project = gradleProject();
    Files.writeString(project.resolve("src/main/java/a/Calc.java"), "// a comment\nclass Calc {}");
    Path opened = build(project, "build/glassbox/classes/main");

    assertThat(OpenedCopies.testClasspath(project, classpath()).classpath()).startsWith(opened);
  }

  @Test
  void anEditWithoutARebuildIsStaleAndNamesTheFile() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Files.writeString(project.resolve("src/main/java/a/Calc.java"), "class Calc { int x; }");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.classpath()).isEqualTo(classpath());
    assertThat(result.warning())
        .startsWith("GlassBox: the opened classes of " + project + " are older than")
        .contains("src/main/java/a/Calc.java changed since the last build")
        .contains("`./gradlew glassboxClasses --rerun`");
  }

  @Test
  void aSaveBetweenTheSnapshotAndTheMarkerIsStaleEvenThoughTheOpenedClassesCameAfterIt()
      throws Exception {
    // The build takes the fingerprint before compilation reads the sources (the Gradle
    // glassboxFingerprint task, the Maven fingerprint goal), so a save that lands between that
    // snapshot and the marker being written still shows up as stale: the marker keeps recording
    // the code from before the save, never the save itself, so "recorded == current" can never
    // happen by accident. Worst case is one extra, safe stale warning; never a false fresh.
    Path project = gradleProject();
    Fingerprint snapshot = SourceFingerprint.of(project, mainSources(project), POLICY);
    Files.writeString(project.resolve("src/main/java/a/Calc.java"), "class Calc { int x; }");
    Path opened = project.resolve("build/glassbox/classes/main");
    Files.createDirectories(opened.resolve("a"));
    Files.writeString(opened.resolve("a/Calc.class"), "class");
    Path workDir = project.resolve("build/glassbox");
    Files.createDirectories(workDir);
    Files.write(workDir.resolve("policy.json"), POLICY);
    Files.writeString(
        workDir.resolve("opened-classes.location"),
        SourceFingerprint.write("build/glassbox/classes/main", snapshot));

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.classpath()).isEqualTo(classpath());
    assertThat(result.warning())
        .startsWith("GlassBox: the opened classes of " + project + " are older than")
        .contains("src/main/java/a/Calc.java changed since the last build");
  }

  @Test
  void aTouchThatOnlyChangesTheTimeIsFresh() throws Exception {
    // A build cache hit, or a plain checkout, restores a file with another build's modification
    // time: content, not timestamps, decides staleness.
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path source = project.resolve("src/main/java/a/Calc.java");
    Files.setLastModifiedTime(source, FileTime.fromMillis(System.currentTimeMillis() + 60_000));

    assertThat(OpenedCopies.testClasspath(project, classpath()).classpath()).startsWith(opened);
  }

  @Test
  void anOldMtimeWithDifferentContentIsStale() throws Exception {
    // rsync -a / cp -p style: the copy keeps the source's older mtime.
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path source = project.resolve("src/main/java/a/Calc.java");
    FileTime original = Files.getLastModifiedTime(source);
    Files.writeString(source, "class Calc { int longerContent; }");
    Files.setLastModifiedTime(source, FileTime.fromMillis(original.toMillis() - 60_000));

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
        .contains("are older than");
  }

  @Test
  void anEditWithTheSameMtimeAsTheBuildIsStale() throws Exception {
    // A coarse timestamp file system can report the same mtime for a build and an edit a moment
    // later; the hash still tells them apart.
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path source = project.resolve("src/main/java/a/Calc.java");
    FileTime same = Files.getLastModifiedTime(source);
    Files.writeString(source, "class Calc { int edited; }");
    Files.setLastModifiedTime(source, same);

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
        .contains("are older than");
  }

  @Test
  void sameSizeAndMtimeButDifferentContentIsStale() throws Exception {
    // Same length, same timestamp: only the content hash tells the edit apart.
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path source = project.resolve("src/main/java/a/Calc.java");
    FileTime same = Files.getLastModifiedTime(source);
    Files.writeString(source, "class Xalc {}");
    Files.setLastModifiedTime(source, same);

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
        .contains("are older than");
  }

  @Test
  void aDeletedMainSourceMakesTheOpenedClassesStale() throws Exception {
    Path project = gradleProject();
    Files.writeString(project.resolve("src/main/java/a/Gone.java"), "class Gone {}");
    build(project, "build/glassbox/classes/main");
    Files.delete(project.resolve("src/main/java/a/Gone.java"));

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
        .contains("are older than")
        .contains("src/main/java/a/Gone.java was removed");
  }

  @Test
  void aNewMainSourceMakesTheOpenedClassesStale() throws Exception {
    Path project = mavenProject();
    build(project, "target/glassbox-classes");
    Files.writeString(project.resolve("src/main/java/a/Added.java"), "class Added {}");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.warning())
        .contains("are older than")
        .contains("src/main/java/a/Added.java was added")
        .contains("`mvn process-classes`");
  }

  @Test
  void aChangedPolicyMakesTheOpenedClassesStale() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Files.writeString(
        project.resolve("build/glassbox/policy.json"), "{\"format\":2}", StandardCharsets.UTF_8);

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
        .contains("are older than")
        .contains("the GlassBox configuration changed since the last build");
  }

  @Test
  void gradleLibraryCopiesReplaceTheirOriginals() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = dir.resolve("cache/client-1.0.jar");
    Path copy = project.resolve("build/glassbox/libraries/test/entries/002/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Files.writeString(
        project.resolve("build/glassbox/libraries/test.replaced"), original + "\t" + copy + "\n");

    assertThat(
            OpenedCopies.testClasspath(project, classpath(project.resolve("bin/main"), original))
                .classpath())
        .containsExactly(opened, project.resolve("bin/main"), copy, annotation());
  }

  @Test
  void mavenLibraryCopiesReplaceTheEntryOfTheSameName() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "target/glassbox-classes");
    Path copy = project.resolve("target/glassbox/libraries/entries/003/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Path original = dir.resolve("m2/client-1.0.jar");

    assertThat(OpenedCopies.testClasspath(project, classpath(original)).classpath())
        .containsExactly(opened, copy, annotation());
  }

  @Test
  void aLibraryCopyWhoseNameIsAmbiguousIsNotUsed() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "target/glassbox-classes");
    Path copy = project.resolve("target/glassbox/libraries/entries/003/classes");
    Files.createDirectories(copy);
    Path one = dir.resolve("one/target/classes");
    Path two = dir.resolve("two/target/classes");

    assertThat(OpenedCopies.testClasspath(project, classpath(one, two)).classpath())
        .containsExactly(opened, one, two, annotation());
  }

  @Test
  void aLocationMarkerFindsTheOpenedClassesOfACustomGradleBuildDirectory() throws Exception {
    Path project = gradleProject();
    // Written relative to the project directory, as the build does, so the cache stays
    // relocatable.
    Path opened = build(project, "out/glassbox/classes/main", project.resolve("out/glassbox"));

    assertThat(OpenedCopies.testClasspath(project, classpath()).classpath()).startsWith(opened);
  }

  @Test
  void aLocationMarkerFindsTheOpenedClassesOfACustomMavenOpenedClassesDirectory() throws Exception {
    Path project = mavenProject();
    Path opened = project.resolve("../elsewhere/glassbox-classes");
    build(opened, opened.toString(), project.resolve("target/glassbox"), project);

    assertThat(OpenedCopies.testClasspath(project, classpath()).classpath()).startsWith(opened);
  }

  @Test
  void aLocationMarkerWithoutADirectoryFallsBackToTheDefaultPath() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path custom = project.resolve("out/glassbox");
    Files.createDirectories(custom);
    Files.writeString(custom.resolve("opened-classes.location"), dir.resolve("gone").toString());

    assertThat(OpenedCopies.testClasspath(project, classpath()).classpath()).startsWith(opened);
  }

  @Test
  void gradleLibraryCopiesAreFoundUnderACustomBuildDirectory() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "out/glassbox/classes/main", project.resolve("out/glassbox"));
    Path original = dir.resolve("cache/client-1.0.jar");
    Path copy = project.resolve("out/glassbox/libraries/test/entries/002/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Files.writeString(
        project.resolve("out/glassbox/libraries/test.replaced"), original + "\t" + copy + "\n");

    assertThat(
            OpenedCopies.testClasspath(project, classpath(project.resolve("bin/main"), original))
                .classpath())
        .containsExactly(opened, project.resolve("bin/main"), copy, annotation());
  }

  @Test
  void mavenLibraryCopiesAreFoundUnderACustomBuildDirectory() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "out/glassbox-classes", project.resolve("out/glassbox"));
    Path copy = project.resolve("out/glassbox/libraries/entries/003/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Path original = dir.resolve("m2/client-1.0.jar");

    assertThat(OpenedCopies.testClasspath(project, classpath(original)).classpath())
        .containsExactly(opened, copy, annotation());
  }

  @Test
  void theProjectDirectoryIsTheNearestDirectoryWithABuildFile() throws Exception {
    Path project = gradleProject();
    Path source = project.resolve("src/main/java/a");

    assertThat(OpenedCopies.projectDir(source)).isEqualTo(project);
    assertThat(OpenedCopies.projectDir(project)).isEqualTo(project);
    assertThat(OpenedCopies.projectDir(dir.resolve("nowhere"))).isNull();
  }

  @Test
  void glassBoxIsUsedWithItsAnnotationJarOrClassDirectory() throws Exception {
    Path classes = dir.resolve("annotation/classes");
    Files.createDirectories(classes.resolve("com/macstab/glassbox"));
    Files.writeString(classes.resolve("com/macstab/glassbox/GlassBox.class"), "");

    assertThat(OpenedCopies.usesGlassBox(List.of(annotation()))).isTrue();
    assertThat(OpenedCopies.usesGlassBox(List.of(classes))).isTrue();
    assertThat(OpenedCopies.usesGlassBox(List.of(dir.resolve("glassbox-api-1.0.0.jar")))).isFalse();
  }

  @Test
  void aSourceDirectoryThatCannotBeReadNeverBlocksTheRun() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    // Recomputing the fingerprint walks the recorded roots; a directory that cannot be listed (as
    // when a running build deletes it mid-walk) makes Files.walk throw past its declared checked
    // exceptions. The run must still start, on the classpath as is, with a warning.
    Path unreadable = Files.createDirectory(project.resolve("src/main/java/a/sub"));
    Files.setPosixFilePermissions(
        unreadable, java.nio.file.attribute.PosixFilePermissions.fromString("---------"));
    try {
      OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

      assertThat(result.classpath()).isEqualTo(classpath());
      assertThat(result.warning()).startsWith("GlassBox: could not check the opened classes:");
    } finally {
      Files.setPosixFilePermissions(
          unreadable, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));
    }
  }

  private Path gradleProject() throws IOException {
    return project("build.gradle.kts");
  }

  private Path mavenProject() throws IOException {
    return project("pom.xml");
  }

  private Path project(String buildFile) throws IOException {
    Path project = dir.resolve("app");
    Files.createDirectories(project.resolve("src/main/java/a"));
    Files.writeString(project.resolve(buildFile), "");
    Files.writeString(project.resolve("src/main/java/a/Calc.java"), "class Calc {}");
    return project;
  }

  /**
   * The opened classes at the default location of a build ({@code build/glassbox} or {@code
   * target/glassbox}), with a marker fingerprinting the project's main sources now.
   */
  private Path build(Path project, String relative) throws IOException {
    Path workDir =
        project.resolve(relative.startsWith("target/") ? "target/glassbox" : "build/glassbox");
    return build(project, relative, workDir);
  }

  /** The opened classes at {@code relative}, with a marker in {@code workDir}. */
  private Path build(Path project, String relative, Path workDir) throws IOException {
    return build(project.resolve(relative), relative, workDir, project);
  }

  /**
   * The opened classes at {@code opened}, with a marker naming it as {@code location} in {@code
   * workDir}, fingerprinting {@code project}'s main sources now.
   */
  private Path build(Path opened, String location, Path workDir, Path project) throws IOException {
    Files.createDirectories(opened.resolve("a"));
    Files.writeString(opened.resolve("a/Calc.class"), "class");
    Files.createDirectories(workDir);
    Files.write(workDir.resolve("policy.json"), POLICY);
    Fingerprint fingerprint = SourceFingerprint.of(project, mainSources(project), POLICY);
    Files.writeString(
        workDir.resolve("opened-classes.location"), SourceFingerprint.write(location, fingerprint));
    return opened;
  }

  private static List<Path> mainSources(Path project) {
    return List.of(project.resolve("src/main/java"));
  }

  private List<Path> classpath(Path... entries) {
    return Stream.concat(Stream.of(entries), Stream.of(annotation())).toList();
  }

  private Path annotation() {
    return dir.resolve("m2/glassbox-annotation-1.0.0.jar");
  }
}
