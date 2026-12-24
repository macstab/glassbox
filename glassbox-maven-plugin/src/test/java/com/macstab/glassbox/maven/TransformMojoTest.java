/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.DefaultArtifact;
import org.apache.maven.artifact.DependencyResolutionRequiredException;
import org.apache.maven.artifact.handler.DefaultArtifactHandler;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.project.DependencyResolutionException;
import org.apache.maven.project.DependencyResolutionResult;
import org.apache.maven.project.MavenProject;
import org.apache.maven.project.ProjectDependenciesResolver;
import org.eclipse.aether.graph.Dependency;
import org.eclipse.aether.graph.DependencyNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TransformMojoTest {

  @TempDir Path directory;

  private Path target;
  private Path classes;
  private Path testSources;
  private final RecordingLog log = new RecordingLog();

  @BeforeEach
  void prepare() throws IOException {
    target = directory.resolve("target");
    classes = Files.createDirectories(target.resolve("classes"));
    testSources = Files.createDirectories(directory.resolve("src/test/java"));
  }

  @Test
  void aProjectWithoutGlassBoxForDeclarationsIsOpenedWithoutResolvingTheTestClasspath()
      throws Exception {
    AtomicInteger resolutions = new AtomicInteger();
    MavenProject project = project();
    TransformMojo mojo =
        mojo(
            project,
            request -> {
              resolutions.incrementAndGet();
              return result(List.of());
            });

    mojo.execute();

    assertEquals(0, resolutions.get());
    assertEquals(
        target.resolve("glassbox-classes").toString(),
        project.getContextValue(ContextKeys.OPENED_CLASSES));
    assertTrue(Files.isRegularFile(target.resolve("glassbox/opened-classes.location")));
    assertTrue(
        log.at("info")
            .contains(
                "GlassBox: 0 @GlassBoxFor declaration(s), 0 element(s)"
                    + " opened in 0 dependency copies"),
        log.messages.toString());
  }

  @Test
  void aResolvedTestDependencyWithoutAFileIsLeftOffTheScannedClasspath() throws Exception {
    Files.writeString(
        testSources.resolve("ShopTest.java"), "// uses @GlassBoxFor\nclass ShopTest {}\n");
    AtomicInteger resolutions = new AtomicInteger();
    Dependency withoutFile =
        new Dependency(new org.eclipse.aether.artifact.DefaultArtifact("org.acme:lib:1.0"), "test");
    MavenProject project = project();
    TransformMojo mojo =
        mojo(
            project,
            request -> {
              resolutions.incrementAndGet();
              return result(List.of(withoutFile));
            });

    mojo.execute();

    assertEquals(1, resolutions.get());
    assertTrue(
        log.at("info")
            .contains(
                "GlassBox: 0 @GlassBoxFor declaration(s), 0 element(s)"
                    + " opened in 0 dependency copies"),
        log.messages.toString());
  }

  @Test
  void aTestClasspathThatCannotBeResolvedFailsWithTheReason() throws Exception {
    Files.writeString(
        testSources.resolve("ShopTest.java"), "// uses @GlassBoxFor\nclass ShopTest {}\n");
    TransformMojo mojo =
        mojo(
            project(),
            request -> {
              throw new DependencyResolutionException(result(List.of()), "org.acme:gone:1.0", null);
            });

    MojoExecutionException e = assertThrows(MojoExecutionException.class, mojo::execute);

    assertTrue(
        e.getMessage()
            .startsWith(
                "GlassBox: the test classpath is needed for the @GlassBoxFor declarations and"
                    + " cannot be resolved: org.acme:gone:1.0"),
        e.getMessage());
    assertTrue(e.getCause() instanceof DependencyResolutionException);
  }

  @Test
  void theCopyIsMadeAgainOnlyWhenTheCompilerOutputChangedAfterIt() throws Exception {
    Files.writeString(classes.resolve("stage.properties"), "stage=compiled");
    MavenProject project = project();
    TransformMojo mojo = mojo(project, request -> result(List.of()));
    mojo.execute();
    TransformMojo.Refresh refresh =
        (TransformMojo.Refresh) project.getContextValue(ContextKeys.REFRESH);
    Path copy = target.resolve("glassbox-classes/stage.properties");

    assertFalse(refresh.ifChanged());

    Files.writeString(classes.resolve("stage.properties"), "stage=enhanced");
    Files.createDirectories(classes.resolve("META-INF"));
    Files.writeString(classes.resolve("META-INF/jandex.idx"), "index");
    assertTrue(refresh.ifChanged());

    assertEquals("stage=enhanced", Files.readString(copy));
    assertTrue(Files.isRegularFile(target.resolve("glassbox-classes/META-INF/jandex.idx")));
    assertTrue(
        log.at("info")
            .contains(
                "GlassBox: target/classes changed after glassbox:transform ran (a plugin later in"
                    + " process-classes wrote to it); opening it again for the tests."),
        log.messages.toString());
    assertFalse(refresh.ifChanged());
  }

  @Test
  void theDigestTellsContentAndNamesApartAndCannotReadWhatIsUnreadable() throws Exception {
    byte[] missing = TransformMojo.digest(directory.resolve("missing"));
    assertTrue(java.util.Arrays.equals(missing, TransformMojo.digest(classes)));
    Files.writeString(classes.resolve("a"), "bc");
    byte[] first = TransformMojo.digest(classes);
    Files.delete(classes.resolve("a"));
    Files.writeString(classes.resolve("ab"), "c");
    assertFalse(java.util.Arrays.equals(first, TransformMojo.digest(classes)));

    assumeTrue(Files.getFileStore(classes).supportsFileAttributeView("posix"));
    Path unreadable = classes.resolve("ab");
    Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("---------"));
    try {
      assumeTrue(!Files.isReadable(unreadable), "running with permissions that read anything");
      MojoExecutionException e =
          assertThrows(MojoExecutionException.class, () -> TransformMojo.digest(classes));
      assertEquals("GlassBox: cannot read " + classes, e.getMessage());
    } finally {
      Files.setPosixFilePermissions(unreadable, PosixFilePermissions.fromString("rw-------"));
    }
  }

  @Test
  void withoutTheExtensionTheGoalAsksForIt() {
    MavenProject project = project();
    project.setContextValue(ContextKeys.ACTIVE, null);
    TransformMojo mojo = mojo(project, request -> result(List.of()));

    MojoFailureException e = assertThrows(MojoFailureException.class, mojo::execute);

    assertTrue(e.getMessage().contains("Add <extensions>true</extensions>"), e.getMessage());
  }

  @Test
  void aProjectTheExtensionSkippedNamesTheConflictingSkipSettingsNotTheExtension() {
    MavenProject project = project();
    project.setContextValue(ContextKeys.ACTIVE, null);
    project.setContextValue(ContextKeys.SKIPPED, Boolean.TRUE);
    TransformMojo mojo = mojo(project, request -> result(List.of()));

    MojoFailureException e = assertThrows(MojoFailureException.class, mojo::execute);

    assertTrue(
        e.getMessage()
            .startsWith(
                "GlassBox: glassbox:transform runs with skip = false, but the build extension"
                    + " resolved skip = true for every glassbox-maven-plugin execution of shop"),
        e.getMessage());
    assertTrue(!e.getMessage().contains("<extensions>"), e.getMessage());
  }

  @Test
  void anUnresolvedCompileClasspathFailsWithAClearMessage() throws Exception {
    MavenProject project =
        new MavenProject() {
          @Override
          public List<String> getCompileClasspathElements()
              throws DependencyResolutionRequiredException {
            throw new DependencyResolutionRequiredException(artifact(null));
          }
        };
    configure(project);
    TransformMojo mojo = mojo(project, request -> result(List.of()));

    MojoExecutionException e = assertThrows(MojoExecutionException.class, mojo::execute);

    assertEquals("GlassBox: the compile classpath is not resolved", e.getMessage());
  }

  @Test
  void aReportThatCannotBeWrittenFailsTheGoal() throws Exception {
    MavenProject project = project();
    TransformMojo mojo = mojo(project, request -> result(List.of()));
    Path occupied = Files.writeString(target.resolve("glassbox"), "a file, not a directory");
    mojo.workDirectory = occupied.toFile();

    MojoExecutionException e = assertThrows(MojoExecutionException.class, mojo::execute);

    assertEquals(
        "GlassBox: cannot write the report " + occupied.resolve("report.json"), e.getMessage());
  }

  @Test
  void anArtifactFileThatDoesNotExistCountsAsNoFileUnderTheConcurrentBuilder() throws Exception {
    Files.write(classes.resolve("Shop.class"), new byte[] {0});
    MavenProject project = project();
    project.setArtifact(artifact(directory.resolve("gone.jar").toFile()));
    TransformMojo mojo = mojo(project, request -> result(List.of()));
    concurrent(mojo.session, project);

    MojoFailureException e = assertThrows(MojoFailureException.class, mojo::execute);

    assertTrue(e.getMessage().contains("the artifact of shop has no file"), e.getMessage());
  }

  @Test
  void anOutputDirectoryThatCannotBeListedIsTakenToHoldClasses() throws Exception {
    assumeTrue(Files.getFileStore(classes).supportsFileAttributeView("posix"));
    MavenProject project = project();
    TransformMojo mojo = mojo(project, request -> result(List.of()));
    concurrent(mojo.session, project);
    Files.setPosixFilePermissions(classes, PosixFilePermissions.fromString("---------"));
    try {
      assumeTrue(!Files.isReadable(classes), "running with permissions that read anything");

      MojoFailureException e = assertThrows(MojoFailureException.class, mojo::execute);

      assertTrue(e.getMessage().contains("-b concurrent"), e.getMessage());
    } finally {
      Files.setPosixFilePermissions(classes, PosixFilePermissions.fromString("rwx------"));
    }
  }

  /** Maven 4's concurrent builder on two threads, with a second project in the reactor. */
  private static void concurrent(MavenSession session, MavenProject project) {
    project.setContextValue(ContextKeys.CONCURRENT_SESSION, Boolean.TRUE);
    session.getRequest().setDegreeOfConcurrency(2);
    session.setProjects(List.of(project, new MavenProject()));
  }

  private MavenProject project() {
    MavenProject project = new MavenProject();
    configure(project);
    return project;
  }

  private void configure(MavenProject project) {
    project.setGroupId("org.acme");
    project.setArtifactId("shop");
    project.setVersion("1.0.0");
    project.setFile(directory.resolve("pom.xml").toFile());
    project.getBuild().setDirectory(target.toString());
    project.getBuild().setOutputDirectory(classes.toString());
    project.addCompileSourceRoot(directory.resolve("src/main/java").toString());
    project.addTestCompileSourceRoot(testSources.toString());
    project.setContextValue(ContextKeys.ACTIVE, Boolean.TRUE);
  }

  private TransformMojo mojo(MavenProject project, ProjectDependenciesResolver resolver) {
    TransformMojo mojo = new TransformMojo(resolver);
    mojo.project = project;
    mojo.session = GlassBoxExtensionTest.session(project);
    mojo.openedClasses = target.resolve("glassbox-classes").toFile();
    mojo.workDirectory = target.resolve("glassbox").toFile();
    mojo.allowGlassBoxInMain = Boolean.FALSE;
    mojo.setLog(log);
    return mojo;
  }

  private static Artifact artifact(File file) {
    Artifact artifact =
        new DefaultArtifact(
            "org.acme", "shop", "1.0.0", "compile", "jar", null, new DefaultArtifactHandler("jar"));
    artifact.setFile(file);
    return artifact;
  }

  private static DependencyResolutionResult result(List<Dependency> dependencies) {
    return new DependencyResolutionResult() {
      @Override
      public DependencyNode getDependencyGraph() {
        return null;
      }

      @Override
      public List<Dependency> getDependencies() {
        return dependencies;
      }

      @Override
      public List<Dependency> getResolvedDependencies() {
        return dependencies;
      }

      @Override
      public List<Dependency> getUnresolvedDependencies() {
        return List.of();
      }

      @Override
      public List<Exception> getCollectionErrors() {
        return List.of();
      }

      @Override
      public List<Exception> getResolutionErrors(Dependency dependency) {
        return List.of();
      }
    };
  }
}
