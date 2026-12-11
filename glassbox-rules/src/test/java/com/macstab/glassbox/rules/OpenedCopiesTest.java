/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class OpenedCopiesTest {

  private static final long BUILD = System.currentTimeMillis() - 60_000;

  @TempDir Path dir;

  @Test
  void aProjectWithoutGlassBoxKeepsItsClasspath() throws Exception {
    Path project = gradleProject();
    List<Path> classpath = List.of(project.resolve("bin/main"), dir.resolve("other.jar"));

    OpenedCopies.Result result =
        OpenedCopies.testClasspath(project, mainSources(project), classpath);

    assertThat(result.classpath()).isEqualTo(classpath);
    assertThat(result.warning()).isNull();
  }

  @Test
  void theOpenedClassesGoFirst() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    List<Path> classpath = classpath(project.resolve("bin/main"), project.resolve("bin/test"));

    OpenedCopies.Result result =
        OpenedCopies.testClasspath(project, mainSources(project), classpath);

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

    assertThat(OpenedCopies.testClasspath(project, mainSources(project), classpath).classpath())
        .containsExactly(opened, project.resolve("target/classes"), annotation());
  }

  @Test
  void missingOpenedClassesAskForAGradleBuild() throws Exception {
    Path project = gradleProject();
    List<Path> classpath = classpath();

    OpenedCopies.Result result =
        OpenedCopies.testClasspath(project, mainSources(project), classpath);

    assertThat(result.classpath()).isEqualTo(classpath);
    assertThat(result.warning())
        .startsWith("GlassBox: the opened classes of " + project + " are missing")
        .contains("`./gradlew glassboxClasses`")
        .contains("run the tests through Gradle");
  }

  @Test
  void missingOpenedClassesAskForAMavenBuildInAMavenProject() throws Exception {
    Path project = mavenProject();

    OpenedCopies.Result result =
        OpenedCopies.testClasspath(project, mainSources(project), classpath());

    assertThat(result.warning())
        .contains("are missing")
        .contains("`mvn process-classes`")
        .contains("run the tests through Maven");
  }

  @Test
  void anEmptyOpenedDirectoryCountsAsMissing() throws Exception {
    Path project = gradleProject();
    Files.createDirectories(project.resolve("build/glassbox/classes/main"));

    assertThat(OpenedCopies.testClasspath(project, mainSources(project), classpath()).warning())
        .contains("are missing");
  }

  @Test
  void aChangedMainSourceMakesTheOpenedClassesStale() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    touch(project.resolve("src/main/java/a/Calc.java"), BUILD + 5_000);
    List<Path> classpath = classpath();

    OpenedCopies.Result result =
        OpenedCopies.testClasspath(project, mainSources(project), classpath);

    assertThat(result.classpath()).isEqualTo(classpath);
    assertThat(result.warning())
        .startsWith("GlassBox: the opened classes of " + project + " are older than")
        .contains("src/main/java/a/Calc.java")
        .contains("`./gradlew glassboxClasses --rerun`");
  }

  @Test
  void aDeletedMainSourceMakesTheOpenedClassesStale() throws Exception {
    Path project = gradleProject();
    Files.writeString(project.resolve("src/main/java/a/Gone.java"), "class Gone {}");
    touchAll(project.resolve("src"), BUILD - 5_000);
    build(project, "build/glassbox/classes/main");
    Files.delete(project.resolve("src/main/java/a/Gone.java"));

    assertThat(OpenedCopies.testClasspath(project, mainSources(project), classpath()).warning())
        .contains("are older than")
        .contains("src/main/java/a");
  }

  @Test
  void aNewMainSourceMakesTheOpenedClassesStale() throws Exception {
    Path project = mavenProject();
    build(project, "target/glassbox-classes");
    Files.writeString(project.resolve("src/main/java/a/Added.java"), "class Added {}");

    assertThat(OpenedCopies.testClasspath(project, mainSources(project), classpath()).warning())
        .contains("are older than")
        .contains("`mvn process-classes`");
  }

  @Test
  void aChangedResourceMakesTheOpenedClassesStale() throws Exception {
    Path project = mavenProject();
    Path resources = project.resolve("src/main/resources");
    Files.createDirectories(resources);
    Files.writeString(resources.resolve("app.properties"), "a=1");
    touchAll(project.resolve("src"), BUILD - 5_000);
    build(project, "target/glassbox-classes");
    touch(resources.resolve("app.properties"), BUILD + 5_000);

    assertThat(
            OpenedCopies.testClasspath(
                    project, List.of(project.resolve("src/main/java"), resources), classpath())
                .warning())
        .contains("app.properties");
  }

  @Test
  void generatedSourcesBelowTheBuildDirectoryAreNotCode() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path generated = project.resolve("build/generated/sources/annotationProcessor/java/main");
    Files.createDirectories(generated);
    touch(Files.writeString(generated.resolve("Gen.java"), "class Gen {}"), BUILD + 5_000);

    List<Path> roots = List.of(project.resolve("src/main/java"), generated);
    assertThat(OpenedCopies.testClasspath(project, roots, classpath()).classpath())
        .startsWith(opened);
  }

  @Test
  void generatedSourcesBelowACustomBuildDirectoryAreNotCode() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "out/glassbox/classes/main");
    Files.writeString(
        project.resolve("out/glassbox/opened-classes.location"), "out/glassbox/classes/main");
    Path generated = project.resolve("out/generated/sources/annotationProcessor/java/main");
    Files.createDirectories(generated);
    touch(Files.writeString(generated.resolve("Gen.java"), "class Gen {}"), BUILD + 5_000);

    List<Path> roots = List.of(project.resolve("src/main/java"), generated);
    assertThat(OpenedCopies.testClasspath(project, roots, classpath()).classpath())
        .startsWith(opened);
  }

  @Test
  void aTestSourceDoesNotMakeTheOpenedClassesStale() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path test = project.resolve("src/test/java/a/CalcTest.java");
    Files.createDirectories(test.getParent());
    touch(Files.writeString(test, "class CalcTest {}"), BUILD + 5_000);

    assertThat(OpenedCopies.testClasspath(project, mainSources(project), classpath()).classpath())
        .startsWith(opened);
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
            OpenedCopies.testClasspath(
                    project, mainSources(project), classpath(project.resolve("bin/main"), original))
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

    assertThat(
            OpenedCopies.testClasspath(project, mainSources(project), classpath(original))
                .classpath())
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

    assertThat(
            OpenedCopies.testClasspath(project, mainSources(project), classpath(one, two))
                .classpath())
        .containsExactly(opened, one, two, annotation());
  }

  @Test
  void aLocationMarkerFindsTheOpenedClassesOfACustomGradleBuildDirectory() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "out/glassbox/classes/main");
    // Written relative to the project directory, as the build does, so the cache stays
    // relocatable.
    Files.writeString(
        project.resolve("out/glassbox/opened-classes.location"), "out/glassbox/classes/main");

    assertThat(OpenedCopies.testClasspath(project, mainSources(project), classpath()).classpath())
        .startsWith(opened);
  }

  @Test
  void aLocationMarkerFindsTheOpenedClassesOfACustomMavenOpenedClassesDirectory() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "../elsewhere/glassbox-classes");
    Files.createDirectories(project.resolve("target/glassbox"));
    Files.writeString(
        project.resolve("target/glassbox/opened-classes.location"), opened.toString());

    assertThat(OpenedCopies.testClasspath(project, mainSources(project), classpath()).classpath())
        .startsWith(opened);
  }

  @Test
  void aLocationMarkerWithoutADirectoryFallsBackToTheDefaultPath() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "build/glassbox/classes/main");
    Path custom = project.resolve("out/glassbox");
    Files.createDirectories(custom);
    Files.writeString(custom.resolve("opened-classes.location"), dir.resolve("gone").toString());

    assertThat(OpenedCopies.testClasspath(project, mainSources(project), classpath()).classpath())
        .startsWith(opened);
  }

  @Test
  void gradleLibraryCopiesAreFoundUnderACustomBuildDirectory() throws Exception {
    Path project = gradleProject();
    Path opened = build(project, "out/glassbox/classes/main");
    Files.writeString(
        project.resolve("out/glassbox/opened-classes.location"), "out/glassbox/classes/main");
    Path original = dir.resolve("cache/client-1.0.jar");
    Path copy = project.resolve("out/glassbox/libraries/test/entries/002/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Files.writeString(
        project.resolve("out/glassbox/libraries/test.replaced"), original + "\t" + copy + "\n");

    assertThat(
            OpenedCopies.testClasspath(
                    project, mainSources(project), classpath(project.resolve("bin/main"), original))
                .classpath())
        .containsExactly(opened, project.resolve("bin/main"), copy, annotation());
  }

  @Test
  void mavenLibraryCopiesAreFoundUnderACustomBuildDirectory() throws Exception {
    Path project = mavenProject();
    Path opened = build(project, "out/glassbox-classes");
    Files.createDirectories(project.resolve("out/glassbox"));
    Files.writeString(
        project.resolve("out/glassbox/opened-classes.location"), "out/glassbox-classes");
    Path copy = project.resolve("out/glassbox/libraries/entries/003/client-1.0.jar");
    Files.createDirectories(copy.getParent());
    Files.writeString(copy, "jar");
    Path original = dir.resolve("m2/client-1.0.jar");

    assertThat(
            OpenedCopies.testClasspath(project, mainSources(project), classpath(original))
                .classpath())
        .containsExactly(opened, copy, annotation());
  }

  @Test
  void aDirectoryThatBecomesUnreadableWhileWalkingNeverBlocksTheRun() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path unreadable = project.resolve("src/main/java/a/sub");
    Files.createDirectory(unreadable);
    touch(Files.writeString(unreadable.resolve("Hidden.java"), "class Hidden {}"), BUILD - 5_000);
    // Adding "sub" changed its parent's own entry too; aged back so the walk reaches "sub" itself
    // instead of reporting "a" as the changed file first.
    touch(unreadable, BUILD - 5_000);
    touch(project.resolve("src/main/java/a"), BUILD - 5_000);
    // Old enough itself not to be the "changed" file the walk looks for; unreadable so the walk
    // fails trying to list what is inside, the way a directory does when deleted mid-walk.
    Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("---------"));
    try {
      List<Path> classpath = classpath();

      OpenedCopies.Result result =
          OpenedCopies.testClasspath(project, mainSources(project), classpath);

      assertThat(result.classpath()).isEqualTo(classpath);
      assertThat(result.warning()).startsWith("GlassBox: could not check the opened classes:");
    } finally {
      Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("rwx------"));
    }
  }

  @Test
  void aBuildDirectoryOnAnotherFileSystemNeverBlocksTheRun() throws Exception {
    Path project = gradleProject();
    build(project, "build/glassbox/classes/main");
    Path zip = dir.resolve("other.zip");
    try (FileSystem zipFs = FileSystems.newFileSystem(zip, Map.of("create", "true"))) {
      Path root = zipFs.getPath("/");
      Path changed = root.resolve("a/Changed.class");
      Files.createDirectories(changed.getParent());
      touch(Files.writeString(changed, "x"), BUILD + 5_000);
      List<Path> classpath = classpath();

      OpenedCopies.Result result = OpenedCopies.testClasspath(project, List.of(root), classpath);

      assertThat(result.classpath()).isEqualTo(classpath);
      assertThat(result.warning()).startsWith("GlassBox: could not check the opened classes:");
    }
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
    touchAll(project.resolve("src"), BUILD - 5_000);
    return project;
  }

  /** The opened copy of a build at {@link #BUILD}, after the sources were written. */
  private static Path build(Path project, String relative) throws IOException {
    Path opened = project.resolve(relative);
    Files.createDirectories(opened.resolve("a"));
    touch(Files.writeString(opened.resolve("a/Calc.class"), "class"), BUILD);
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

  private static Path touch(Path path, long millis) throws IOException {
    Files.setLastModifiedTime(path, FileTime.fromMillis(millis));
    return path;
  }

  private static void touchAll(Path root, long millis) throws IOException {
    try (Stream<Path> paths = Files.walk(root)) {
      for (Path path : paths.toList()) {
        touch(path, millis);
      }
    }
  }
}
