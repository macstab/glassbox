/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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

  @ParameterizedTest
  @ValueSource(strings = {"build.gradle.kts", "build.gradle"})
  void aProjectWithAPomAndAGradleBuildFileIsBuiltWithGradle(String gradleBuildFile)
      throws Exception {
    Path project = mavenProject();
    Files.writeString(project.resolve(gradleBuildFile), "");

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
        .contains("`./gradlew glassboxClasses`");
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
        .contains("the GlassBox configuration or the project version changed since the last build");
  }

  @Test
  void gradleLibraryCopiesReplaceTheirOriginals() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = original("cache/client-1.0.jar");
    Path copy = project.resolve("build/glassbox/libraries/test/entries/002/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Files.writeString(
        project.resolve("build/glassbox/libraries/test.replaced"), original + "\t" + copy + "\n");
    recordLibraries(project, project.resolve("build/glassbox"), declaring(), original);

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
    Path original = original("m2/client-1.0.jar");
    recordLibraries(project, project.resolve("target/glassbox"), declaring(), original);

    assertThat(OpenedCopies.testClasspath(project, classpath(original)).classpath())
        .containsExactly(opened, copy, annotation());
  }

  @Test
  void freshLibraryCopiesAreSwappedWithoutAWarning() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");

    OpenedCopies.Result result =
        OpenedCopies.testClasspath(project, classpath(project.resolve("bin/main"), original));

    assertThat(result.classpath()).contains(copy(project)).doesNotContain(original);
    assertThat(result.classpath()).startsWith(opened);
    assertThat(result.warning()).isNull();
  }

  @Test
  void aChangedTestSourceKeepsTheOriginalsAndNamesTheFile() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(
        project.resolve("src/test/java/a/CalcTest.java"), "@GlassBoxFor class CalcTest {}");

    OpenedCopies.Result result =
        OpenedCopies.testClasspath(project, classpath(project.resolve("bin/main"), original));

    assertThat(result.classpath())
        .containsExactly(opened, project.resolve("bin/main"), original, annotation());
    assertThat(result.warning())
        .startsWith("GlassBox: the library copies of " + project + " are older than")
        .contains("src/test/java/a/CalcTest.java changed since the last build")
        .contains("`./gradlew glassboxLibrariesTest`");
  }

  @Test
  void aNewTestSourceKeepsTheOriginals() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(
        project.resolve("src/test/java/a/OtherTest.java"), "@GlassBoxFor class OtherTest {}");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(original).doesNotContain(copy(project));
    assertThat(result.warning())
        .contains("src/test/java/a/OtherTest.java was added since the last build");
  }

  @Test
  void aNewTestSourceWithoutADeclarationIsIgnored() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(project.resolve("src/test/java/a/OtherTest.java"), "class OtherTest {}");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(copy(project)).doesNotContain(original);
    assertThat(result.warning()).isNull();
  }

  @Test
  void aDeclarationOnlyInACommentOrStringIsNoDeclaration() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(
        project.resolve("src/test/java/a/OtherTest.java"),
        "// @GlassBoxFor(X.class)\n/* @com.macstab.glassbox.api.GlassBoxFor */\n"
            + "class OtherTest { String s = \"@GlassBoxFor\"; }");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(copy(project));
    assertThat(result.warning()).isNull();
  }

  @Test
  void aQualifiedDeclarationInAnExistingTestSourceIsReported() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(project.resolve("src/test/java/a/PlainTest.java"), "class PlainTest {}");
    recordLibraries(project, project.resolve("build/glassbox"), List.of(), original);
    Files.writeString(
        project.resolve("src/test/java/a/PlainTest.java"),
        "@com.macstab.glassbox.api.GlassBoxFor(type = X.class) class PlainTest {}");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(original).doesNotContain(copy(project));
    assertThat(result.warning()).contains("src/test/java/a/PlainTest.java changed");
  }

  @Test
  void anEditOfATestSourceWithoutADeclarationKeepsTheCopies() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Files.writeString(project.resolve("src/test/java/a/PlainTest.java"), "class PlainTest {}");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(
        project.resolve("src/test/java/a/PlainTest.java"), "class PlainTest { int edited; }");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(copy(project)).doesNotContain(original);
    assertThat(result.warning()).isNull();
  }

  @Test
  void aRemovedTestSourceWithoutADeclarationIsIgnored() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Files.writeString(project.resolve("src/test/java/a/PlainTest.java"), "class PlainTest {}");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.delete(project.resolve("src/test/java/a/PlainTest.java"));

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(copy(project));
    assertThat(result.warning()).isNull();
  }

  @Test
  void aRemovedTestSourceKeepsTheOriginals() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.delete(project.resolve("src/test/java/a/CalcTest.java"));

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(original).doesNotContain(copy(project));
    assertThat(result.warning())
        .contains("src/test/java/a/CalcTest.java was removed since the last build");
  }

  @Test
  void aChangedLibraryJarKeepsTheOriginals() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(original, "a different jar");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(original).doesNotContain(copy(project));
    assertThat(result.warning()).contains("client-1.0.jar changed since the last build");
  }

  @Test
  void aNewVersionOfALibraryKeepsTheOriginals() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    gradleLibrary(project, "cache/client-1.0.jar");
    Path bumped = original("cache/client-2.0.jar");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(bumped));

    assertThat(result.classpath()).contains(bumped).doesNotContain(copy(project));
    assertThat(result.warning())
        .contains("client-1.0.jar is not on the classpath of this run")
        .contains("`./gradlew glassboxLibrariesTest`");
  }

  @Test
  void aChangedPolicyKeepsTheOriginalsOfTheLibraryCopies() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    // The main marker is rebuilt for the new policy, only the library record is still the old one.
    build(
        project,
        "build/glassbox/classes/main",
        project.resolve("build/glassbox"),
        "{\"format\":2}");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(original).doesNotContain(copy(project));
    assertThat(result.warning())
        .startsWith("GlassBox: the library copies of")
        .contains("the GlassBox configuration changed since the last build");
  }

  @Test
  void libraryCopiesWithoutARecordAreNeverSwapped() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.delete(project.resolve("build/glassbox/libraries/" + LibraryFingerprint.FILE_NAME));

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).containsExactly(opened, original, annotation());
    assertThat(result.warning())
        .contains("library copies")
        .contains("without a record")
        .contains("`./gradlew glassboxLibrariesTest`");
  }

  @Test
  void aRecordInAnOldFormatIsNeverFresh() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(
        project.resolve("build/glassbox/libraries/" + LibraryFingerprint.FILE_NAME),
        "library-copies\nformat=3\n");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).contains(original).doesNotContain(copy(project));
    assertThat(result.warning()).contains("without a record");
  }

  @Test
  void aStaleLibraryRecordDoesNotHideTheOpenedMainClasses() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.writeString(project.resolve("src/test/java/a/CalcTest.java"), "class Changed {}");

    assertThat(OpenedCopies.testClasspath(project, classpath(original)).classpath())
        .startsWith(opened);
  }

  @Test
  void aDeclarationAddedWhereNoLibraryWasCopiedIsReported() throws Exception {
    // The first @GlassBoxFor in a project that had none: no copies yet, a record that says so.
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    recordLibraries(project, project.resolve("build/glassbox"), List.of());
    Files.writeString(
        project.resolve("src/test/java/a/NewTest.java"), "@GlassBoxFor class NewTest {}");

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
        .contains("src/test/java/a/NewTest.java was added since the last build");
  }

  @Test
  void aProjectWithoutAnyDeclarationNeverWarns() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    recordLibraries(project, project.resolve("build/glassbox"), List.of());
    Files.writeString(project.resolve("src/test/java/a/CalcTest.java"), "class Edited {}");
    Files.writeString(project.resolve("src/test/java/a/NewTest.java"), "class NewTest {}");
    build(
        project,
        "build/glassbox/classes/main",
        project.resolve("build/glassbox"),
        "{\"format\":1,\"other\":true}");

    assertThat(OpenedCopies.testClasspath(project, classpath()).warning()).isNull();
  }

  @Test
  void projectsWithoutLibraryCopiesOrARecordAreLeftAlone() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.classpath()).startsWith(opened);
    assertThat(result.warning()).isNull();
  }

  @Test
  void mavenLibraryCopiesFollowTheSameRecord() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "target/glassbox-classes");
    Path copy = project.resolve("target/glassbox/libraries/entries/003/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Path original = original("m2/client-1.0.jar");
    recordLibraries(project, project.resolve("target/glassbox"), declaring(), original);
    Files.writeString(project.resolve("src/test/java/a/CalcTest.java"), "class Changed {}");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).containsExactly(opened, original, annotation());
    assertThat(result.warning())
        .contains("src/test/java/a/CalcTest.java changed since the last build")
        .contains("`mvn process-classes`");
  }

  @Test
  void aSameNamedEntryBesideTheListedOriginalKeepsItsPlace() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Path other = original("other/client-1.0.jar");

    assertThat(OpenedCopies.testClasspath(project, classpath(original, other)).classpath())
        .containsExactly(opened, copy(project), other, annotation());
  }

  @Test
  void aListedCopyThatIsGoneLeavesItsOriginal() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Files.delete(copy(project));

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

    assertThat(result.classpath()).containsExactly(opened, original, annotation());
    assertThat(result.warning()).isNull();
  }

  @Test
  void aLineOfTheLibraryListWithoutATabIsSkipped() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Path list = project.resolve("build/glassbox/libraries/test.replaced");
    Files.writeString(list, "\n" + dir.resolve("damaged.jar") + "\n" + Files.readString(list));

    assertThat(OpenedCopies.testClasspath(project, classpath(original)).classpath())
        .containsExactly(opened, copy(project), annotation());
  }

  @Test
  void aLibraryRecordThatCannotBeReadNeverBlocksTheRun() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path original = gradleLibrary(project, "cache/client-1.0.jar");
    Path record = project.resolve("build/glassbox/libraries/" + LibraryFingerprint.FILE_NAME);

    withoutPermissions(
        record,
        () -> {
          OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(original));

          assertThat(result.classpath()).isEqualTo(classpath(original));
          assertThat(result.warning())
              .isEqualTo("GlassBox: could not check the opened classes: " + record);
        });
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
  void aChangedProjectVersionMakesTheOpenedClassesStale() throws Exception {
    // With closeExpired an until reached by the new version stops opening the element: the build
    // takes the version as an input of glassboxClasses, so the copy it would write now differs.
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path version = project.resolve("build/glassbox/" + PolicyFiles.VERSION_FILE);
    Files.writeString(version, "1.9.0\n");
    // Re-record the marker as the build does after writing the version file.
    build(project, "build/glassbox/classes/main");
    List<Path> classpath = classpath(project.resolve("bin/main"));
    assertThat(OpenedCopies.testClasspath(project, classpath).warning()).isNull();

    Files.writeString(version, "2.0.0\n");
    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath);

    assertThat(result.classpath()).isEqualTo(classpath);
    assertThat(result.warning())
        .contains(
            "are older than your code (the GlassBox configuration or the project version changed");
  }

  @Test
  void aMavenCopyReplacesItsRecordedOriginalAlsoBesideAnotherJarOfTheSameName() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "target/glassbox-classes");
    Path copy = project.resolve("target/glassbox/libraries/entries/003/core-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Path original = original("m2/com/a/core/1.0/core-1.0.jar");
    Path unrelated = original("m2/com/b/core/1.0/core-1.0.jar");
    recordLibraries(project, project.resolve("target/glassbox"), declaring(), original);

    OpenedCopies.Result result =
        OpenedCopies.testClasspath(project, classpath(original, unrelated));

    assertThat(result.classpath()).containsExactly(opened, copy, unrelated, annotation());
    assertThat(result.warning()).isNull();
  }

  @Test
  void mavenCopiesOfTwoOriginalsOfTheSameNameAreNotSwappedSilently() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "target/glassbox-classes");
    Path first = project.resolve("target/glassbox/libraries/entries/003/core-1.0.jar");
    Path second = project.resolve("target/glassbox/libraries/entries/005/core-1.0.jar");
    for (Path copy : List.of(first, second)) {
      Files.createDirectories(copy.getParent());
      Files.writeString(copy, "jar");
    }
    Path one = original("m2/com/a/core/1.0/core-1.0.jar");
    Path two = original("m2/com/b/core/1.0/core-1.0.jar");
    recordLibraries(project, project.resolve("target/glassbox"), declaring(), one, two);

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(one, two));

    // Which copy belongs to which original the name cannot tell: a test compiled against the
    // opened library member must not start silently against the original.
    assertThat(result.classpath()).containsExactly(opened, one, two, annotation());
    assertThat(result.warning())
        .startsWith("GlassBox: the library copies of " + project)
        .contains(first + ", " + second)
        .contains("Run the tests through Maven.");
  }

  @Test
  void theOneMavenCopyOfTwoRecordedOriginalsOfTheSameNameIsNotSwappedSilently() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "target/glassbox-classes");
    Path copy = project.resolve("target/glassbox/libraries/entries/003/core-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Path one = original("m2/com/a/core/1.0/core-1.0.jar");
    Path two = original("m2/com/b/core/1.0/core-1.0.jar");
    recordLibraries(project, project.resolve("target/glassbox"), declaring(), one, two);

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(one, two));

    assertThat(result.classpath()).containsExactly(opened, one, two, annotation());
    assertThat(result.warning()).contains(copy.toString());
  }

  @Test
  void aMavenCopyWhoseOriginalIsNotOnTheClasspathIsNamed() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "target/glassbox-classes");
    Path present = project.resolve("target/glassbox/libraries/entries/003/client-1.0.jar");
    Path absent = project.resolve("target/glassbox/libraries/entries/004/other-1.0.jar");
    for (Path copy : List.of(present, absent)) {
      Files.createDirectories(copy.getParent());
      Files.writeString(copy, "jar");
    }
    Path client = original("m2/client-1.0.jar");
    Path other = original("m2/other-1.0.jar");
    recordLibraries(project, project.resolve("target/glassbox"), declaring(), client, other);

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath(client));

    assertThat(result.classpath()).containsExactly(opened, present, annotation());
    assertThat(result.warning()).contains(absent.toString()).doesNotContain(present.toString());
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
    Path original = original("cache/client-1.0.jar");
    Path copy = project.resolve("out/glassbox/libraries/test/entries/002/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Files.writeString(
        project.resolve("out/glassbox/libraries/test.replaced"), original + "\t" + copy + "\n");
    recordLibraries(project, project.resolve("out/glassbox"), declaring(), original);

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
    Path original = original("m2/client-1.0.jar");
    recordLibraries(project, project.resolve("out/glassbox"), declaring(), original);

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
  void aSubprojectWithoutABuildFileIsTheProjectDirectoryWhenItHoldsTheOpenedClasses()
      throws Exception {
    Path root = gradleProject();
    Path subproject = root.resolve("sub");
    Files.createDirectories(subproject.resolve("src/main/java/b"));
    build(subproject, "build/glassbox/classes/main");

    assertThat(OpenedCopies.projectDir(subproject.resolve("src/main/java/b")))
        .isEqualTo(subproject);
    assertThat(OpenedCopies.projectDir(root.resolve("src/main/java/a"))).isEqualTo(root);
  }

  @Test
  void aSubprojectWithoutABuildFileIsFoundByACustomBuildDirectoryMarker() throws Exception {
    Path root = gradleProject();
    Path subproject = root.resolve("sub");
    Files.createDirectories(subproject.resolve("src/main/java/b"));
    build(subproject, "out/glassbox/classes/main", subproject.resolve("out/glassbox"));

    assertThat(OpenedCopies.projectDir(subproject.resolve("src/main/java/b")))
        .isEqualTo(subproject);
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
  void glassBoxIsUsedWithEitherAnnotationInAnyJarOrDirectoryWhateverItIsNamed() throws Exception {
    Path api = dir.resolve("libs/renamed-api.jar");
    jarWith(api, "com/macstab/glassbox/api/GlassBoxFor.class");
    Path annotation = dir.resolve("libs/renamed-annotation.jar");
    jarWith(annotation, "com/macstab/glassbox/GlassBox.class");
    Path other = dir.resolve("libs/other.jar");
    jarWith(other, "com/macstab/glassbox/api/Access.class");
    Path apiClasses = dir.resolve("api/classes");
    Files.createDirectories(apiClasses.resolve("com/macstab/glassbox/api"));
    Files.writeString(apiClasses.resolve("com/macstab/glassbox/api/GlassBoxFor.class"), "");

    assertThat(OpenedCopies.usesGlassBox(List.of(other, api))).isTrue();
    assertThat(OpenedCopies.usesGlassBox(List.of(annotation))).isTrue();
    assertThat(OpenedCopies.usesGlassBox(List.of(apiClasses))).isTrue();
    assertThat(OpenedCopies.usesGlassBox(List.of(other))).isFalse();
    assertThat(OpenedCopies.usesGlassBox(List.of(dir.resolve("libs/missing.jar")))).isFalse();
  }

  @Test
  void anEntryNamedLikeTheAnnotationJarThatIsNoJarIsCheckedForTheAnnotations() throws Exception {
    Path classes = Files.createDirectories(dir.resolve("glassbox-annotation"));

    assertThat(OpenedCopies.usesGlassBox(List.of(classes))).isFalse();

    Files.createDirectories(classes.resolve("com/macstab/glassbox"));
    Files.writeString(classes.resolve("com/macstab/glassbox/GlassBox.class"), "");

    assertThat(OpenedCopies.usesGlassBox(List.of(classes))).isTrue();
  }

  @Test
  void anEntryThatIsNeitherADirectoryNorARegularFileHoldsNoAnnotation() {
    Path device = Path.of("/dev/null");
    assumeTrue(Files.exists(device), "no /dev/null on this system");

    assertThat(OpenedCopies.usesGlassBox(List.of(device))).isFalse();
  }

  @Test
  void aJarIsAskedAgainOnceItChanged() throws Exception {
    Path jar = dir.resolve("libs/project-api.jar");
    jarWith(jar, "com/macstab/glassbox/api/Access.class");
    assertThat(OpenedCopies.usesGlassBox(List.of(jar))).isFalse();
    assertThat(OpenedCopies.usesGlassBox(List.of(jar))).isFalse();

    jarWith(jar, "com/macstab/glassbox/api/GlassBoxFor.class");
    Files.setLastModifiedTime(jar, FileTime.fromMillis(System.currentTimeMillis() + 60_000));

    assertThat(OpenedCopies.usesGlassBox(List.of(jar))).isTrue();
  }

  @Test
  void aProjectWithOnlyTheApiJarGetsItsLibraryCopies() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path api = dir.resolve("m2/glassbox-api-1.0.0.jar");
    jarWith(api, "com/macstab/glassbox/api/GlassBoxFor.class");

    assertThat(OpenedCopies.testClasspath(project, List.of(project.resolve("bin/main"), api)))
        .extracting(OpenedCopies.Result::classpath)
        .isEqualTo(List.of(opened, project.resolve("bin/main"), api));
  }

  private static void jarWith(Path jar, String entry) throws IOException {
    Files.createDirectories(jar.getParent());
    try (java.util.zip.ZipOutputStream out =
        new java.util.zip.ZipOutputStream(Files.newOutputStream(jar))) {
      out.putNextEntry(new java.util.zip.ZipEntry(entry));
      out.closeEntry();
    }
  }

  @Test
  void aSourceDirectoryThatCannotBeReadNeverBlocksTheRun() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    // Recomputing the fingerprint walks the recorded roots; a directory that cannot be listed (as
    // when a running build deletes it mid-walk) makes Files.walk throw past its declared checked
    // exceptions. The run must still start, on the classpath as is, with a warning.
    assumeTrue(
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
        "no POSIX permissions on this file system");
    Path unreadable = Files.createDirectory(project.resolve("src/main/java/a/sub"));
    Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("---------"));
    try {
      OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

      assertThat(result.classpath()).isEqualTo(classpath());
      assertThat(result.warning()).startsWith("GlassBox: could not check the opened classes:");
    } finally {
      Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("rwx------"));
    }
  }

  @Test
  void aMavenMarkerWithoutAFingerprintAsksForAMavenRebuild() throws Exception {
    Path project = mavenProject();
    Path opened = project.resolve("target/glassbox-classes");
    Files.createDirectories(opened.resolve("a"));
    Files.writeString(opened.resolve("a/Calc.class"), "class");
    Path workDir = Files.createDirectories(project.resolve("target/glassbox"));
    Files.writeString(workDir.resolve("opened-classes.location"), "target/glassbox-classes");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.classpath()).isEqualTo(classpath());
    assertThat(result.warning())
        .contains("without a fingerprint")
        .contains("`mvn process-classes`")
        .doesNotContain("--rerun")
        .contains("run the tests through Maven");
  }

  @Test
  void aBuildFromBeforeTheMarkerIsFoundAtEitherDefaultLocation() throws Exception {
    for (String relative : List.of("target/glassbox-classes", "build/glassbox/classes/main")) {
      Path project = Files.createDirectories(dir.resolve("legacy-" + relative.hashCode()));
      Files.writeString(project.resolve("build.gradle.kts"), "");
      Files.createDirectories(project.resolve(relative).resolve("a"));
      Files.writeString(project.resolve(relative).resolve("a/Calc.class"), "class");

      assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
          .as(relative)
          .contains("without a fingerprint")
          .doesNotContain("are missing");
    }
  }

  @Test
  void withBothDefaultLocationsTheBuildWhoseOldestFileIsNewerIsTaken() throws Exception {
    Path project = gradleProject();
    Path gradle = project.resolve("build/glassbox/classes/main");
    Path maven = project.resolve("target/glassbox-classes");
    for (Path opened : List.of(gradle, maven)) {
      Files.createDirectories(opened.resolve("a"));
      Files.writeString(opened.resolve("a/Calc.class"), "class");
    }

    for (Path newer : List.of(maven, gradle)) {
      Path older = newer.equals(maven) ? gradle : maven;
      Files.setLastModifiedTime(older.resolve("a/Calc.class"), FileTime.fromMillis(1_000_000L));
      Files.setLastModifiedTime(newer.resolve("a/Calc.class"), FileTime.fromMillis(9_000_000L));

      // Neither has a marker: both are found, and the run is warned about the missing fingerprint.
      assertThat(OpenedCopies.testClasspath(project, classpath()).warning())
          .contains("without a fingerprint");
    }
  }

  @Test
  void withTwoBuildsOfAMarkerTheNewerOpenedClassesAreTaken() throws Exception {
    Path project = gradleProject();
    Path one = build(project, "one/glassbox/classes/main", project.resolve("one/glassbox"));
    Path two = build(project, "two/glassbox/classes/main", project.resolve("two/glassbox"));

    // Which one the directory listing yields first does not matter: the newer build wins.
    Files.setLastModifiedTime(one.resolve("a/Calc.class"), FileTime.fromMillis(1_000_000L));
    Files.setLastModifiedTime(two.resolve("a/Calc.class"), FileTime.fromMillis(9_000_000L));
    assertThat(OpenedCopies.testClasspath(project, classpath()).classpath()).startsWith(two);

    Files.setLastModifiedTime(one.resolve("a/Calc.class"), FileTime.fromMillis(19_000_000L));
    assertThat(OpenedCopies.testClasspath(project, classpath()).classpath()).startsWith(one);
  }

  @Test
  void aMarkerWithAnEmptyLocationFallsBackToTheDefaultPath() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Fingerprint fingerprint = SourceFingerprint.of(project, mainSources(project), POLICY);
    Files.writeString(
        project.resolve("build/glassbox/opened-classes.location"),
        SourceFingerprint.write("", fingerprint));

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    // The default location is found, but the marker that named no location carries no usable
    // fingerprint for it, so the run is warned instead of blocked.
    assertThat(opened).isDirectory();
    assertThat(result.classpath()).isEqualTo(classpath());
    assertThat(result.warning()).contains("without a fingerprint");
  }

  @Test
  void aBlankMarkerFallsBackToTheDefaultPath() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Files.writeString(project.resolve("build/glassbox/opened-classes.location"), " \n");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.classpath()).isEqualTo(classpath());
    assertThat(result.warning()).contains("without a fingerprint");
  }

  @Test
  void aSubprojectWithoutABuildFileIsTheProjectDirectoryWhenItHoldsMavenOpenedClasses()
      throws Exception {
    Path root = mavenProject();
    Path module = root.resolve("module");
    Files.createDirectories(module.resolve("target/glassbox-classes"));

    assertThat(OpenedCopies.projectDir(module.resolve("src/main/java"))).isEqualTo(module);
  }

  @Test
  void aFileThatVanishedIsNeverTheOldest() {
    assertThat(OpenedCopies.modified(dir.resolve("gone.class"))).isEqualTo(Long.MAX_VALUE);
  }

  @Test
  void theReasonOfAFailureIsTheMessageOfItsIoCauseElseOfItselfElseItsType() {
    assertThat(OpenedCopies.reason(new UncheckedIOException(new IOException("disk gone"))))
        .isEqualTo("disk gone");
    assertThat(OpenedCopies.reason(new UncheckedIOException("walk", new IOException())))
        .isEqualTo("IOException");
    assertThat(OpenedCopies.reason(new IllegalArgumentException("bad path"))).isEqualTo("bad path");
    assertThat(OpenedCopies.reason(new IllegalStateException())).isEqualTo("IllegalStateException");
  }

  @Test
  void aMarkerThatCannotBeReadFallsBackToTheDefaultPath() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path marker = project.resolve("build/glassbox/opened-classes.location");

    withoutPermissions(
        marker,
        () -> {
          OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

          assertThat(result.classpath()).isEqualTo(classpath());
          assertThat(result.warning()).contains("without a fingerprint");
        });
  }

  @Test
  void aProjectDirectoryThatCannotBeListedNeverBlocksTheRun() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    assumeTrue(
        FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
        "no POSIX permissions on this file system");
    Set<PosixFilePermission> before = Files.getPosixFilePermissions(project);
    // Searchable but not listable: the build files are found by path, the markers cannot be listed.
    Files.setPosixFilePermissions(project, PosixFilePermissions.fromString("--x------"));
    try {
      assumeTrue(!Files.isReadable(project), "permissions do not bind this user (root?)");

      OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

      assertThat(result.classpath()).isEqualTo(classpath());
      assertThat(result.warning()).startsWith("GlassBox: could not check the opened classes:");
    } finally {
      Files.setPosixFilePermissions(project, before);
    }
  }

  @Test
  void anOpenedDirectoryThatCannotBeListedNeverBlocksTheRun() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");

    withoutPermissions(
        opened,
        () -> {
          OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

          assertThat(result.classpath()).isEqualTo(classpath());
          assertThat(result.warning()).startsWith("GlassBox: could not check the opened classes:");
        });
  }

  @Test
  void aLibraryListThatCannotBeReadNeverBlocksTheRun() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path list = project.resolve("build/glassbox/libraries/test.replaced");
    Files.createDirectories(list.getParent());
    Files.writeString(list, dir.resolve("client.jar") + "\t" + dir.resolve("copy.jar") + "\n");

    withoutPermissions(
        list,
        () -> {
          OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

          assertThat(result.classpath()).isEqualTo(classpath());
          assertThat(result.warning()).startsWith("GlassBox: could not check the opened classes:");
        });
  }

  @Test
  void aMavenLibraryEntryThatIsNoDirectoryNeverBlocksTheRun() throws Exception {
    Path project = mavenProject();
    build(project, "target/glassbox-classes");
    Path entries = Files.createDirectories(project.resolve("target/glassbox/libraries/entries"));
    Files.writeString(entries.resolve("001"), "not a directory");

    OpenedCopies.Result result = OpenedCopies.testClasspath(project, classpath());

    assertThat(result.classpath()).isEqualTo(classpath());
    assertThat(result.warning()).startsWith("GlassBox: could not check the opened classes:");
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
    Files.createDirectories(project.resolve("src/test/java/a"));
    Files.writeString(project.resolve("src/test/java/a/CalcTest.java"), "class CalcTest {}");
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
    return build(opened, location, workDir, project, new String(POLICY, UTF_8));
  }

  private Path build(Path project, String relative, Path workDir, String policy)
      throws IOException {
    return build(project.resolve(relative), relative, workDir, project, policy);
  }

  private Path build(Path opened, String location, Path workDir, Path project, String policy)
      throws IOException {
    byte[] policyBytes = policy.getBytes(UTF_8);
    Files.createDirectories(opened.resolve("a"));
    Files.writeString(opened.resolve("a/Calc.class"), "class");
    Files.createDirectories(workDir);
    Files.write(workDir.resolve("policy.json"), policyBytes);
    Fingerprint fingerprint =
        SourceFingerprint.of(
            project,
            mainSources(project),
            SourceFingerprint.policyBytes(
                workDir.resolve("policy.json"), workDir.resolve(PolicyFiles.VERSION_FILE)));
    Files.writeString(
        workDir.resolve("opened-classes.location"), SourceFingerprint.write(location, fingerprint));
    return opened;
  }

  /** A library jar that exists, so the library step can record it. */
  private Path original(String relative) throws IOException {
    Path jar = dir.resolve(relative);
    Files.createDirectories(jar.getParent());
    Files.writeString(jar, "original jar");
    return jar;
  }

  private Path copy(Path project) {
    return project.resolve("build/glassbox/libraries/test/entries/002/client-1.0.jar");
  }

  /** A Gradle library step's output for one original: the copy, the list and the record. */
  private Path gradleLibrary(Path project, String relative) throws IOException {
    Path original = original(relative);
    Path copy = copy(project);
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Files.writeString(
        project.resolve("build/glassbox/libraries/test.replaced"), original + "\t" + copy + "\n");
    recordLibraries(project, project.resolve("build/glassbox"), declaring(), original);
    return original;
  }

  /**
   * The record the library step writes next to the copies in {@code workDir}: the project's test
   * sources and the originals now.
   */
  private void recordLibraries(
      Path project, Path workDir, List<Declaration> declarations, Path... originals)
      throws IOException {
    Path libraries = Files.createDirectories(workDir.resolve("libraries"));
    LibraryFingerprint record =
        LibraryFingerprint.of(
            project,
            LibraryFingerprint.testSources(
                project, project.resolve("build"), List.of(project.resolve("src/test/java"))),
            POLICY,
            List.of(originals),
            declarations);
    Files.writeString(libraries.resolve(LibraryFingerprint.FILE_NAME), record.write());
  }

  /** The one declaration of the project: {@code CalcTest} opens a library class. */
  private static List<Declaration> declaring() {
    return List.of(new Declaration("a.CalcTest", "a.Client", Map.of(), "a/CalcTest.java", 1));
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
