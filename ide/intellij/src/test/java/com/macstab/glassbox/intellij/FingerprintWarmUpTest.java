/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.intellij.execution.configurations.JavaParameters;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import com.macstab.glassbox.rules.OpenedCopies;
import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * The first test run of a session hashes all main sources, on the EDT: the warm-up does that in the
 * background when the project opens, so the run finds the hashes cached. The cache is observed by
 * its effect: once the hashes exist, a run does not read the sources again, so even a source the
 * process can no longer read does not stop the run from using the opened classes.
 */
public class FingerprintWarmUpTest extends LightJavaCodeInsightFixtureTestCase {

  private static final long BUILD = System.currentTimeMillis() - 60_000;
  private static final byte[] POLICY = "{\"format\":1}".getBytes(StandardCharsets.UTF_8);

  private Path project;
  private Path source;
  private VirtualFile contentRoot;
  private VirtualFile sourceRoot;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    project = FileUtil.createTempDirectory("glassbox", "warmup").toPath().toRealPath();
    Files.writeString(project.resolve("build.gradle.kts"), "");
    source = project.resolve("src/main/java/a/Calc.java");
    Files.createDirectories(source.getParent());
    Files.writeString(source, "package a; class Calc {}");
    touch(source.getParent(), BUILD - 5_000);
    touch(source, BUILD - 5_000);
    touch(project.resolve("src/main/java"), BUILD - 5_000);
    contentRoot = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(project);
    sourceRoot =
        LocalFileSystem.getInstance().refreshAndFindFileByNioFile(project.resolve("src/main/java"));
    PsiTestUtil.addContentRoot(getModule(), contentRoot);
    PsiTestUtil.addSourceRoot(getModule(), sourceRoot);
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      Files.setPosixFilePermissions(source, PosixFilePermissions.fromString("rw-r--r--"));
      PsiTestUtil.removeSourceRoot(getModule(), sourceRoot);
      PsiTestUtil.removeContentEntry(getModule(), contentRoot);
    } catch (Throwable e) {
      addSuppressedException(e);
    } finally {
      super.tearDown();
    }
  }

  public void testTheWarmUpHashesTheSourcesSoALaterRunDoesNotReadThemAgain() throws Exception {
    build();
    usesGlassBox();

    warmUp();
    Files.setPosixFilePermissions(source, PosixFilePermissions.fromString("---------"));
    OpenedCopies.Result run = OpenedCopies.testClasspath(project, glassBoxClasspath());

    assertNull(run.warning(), run.warning());
    assertEquals(project.resolve("build/glassbox/classes/main"), run.classpath().get(0));
  }

  public void testWithoutTheWarmUpTheRunHashesThemItself() throws Exception {
    build();
    usesGlassBox();

    Files.setPosixFilePermissions(source, PosixFilePermissions.fromString("---------"));
    OpenedCopies.Result run = OpenedCopies.testClasspath(project, glassBoxClasspath());

    assertNotNull("the sources were hashed from the cache", run.warning());
  }

  public void testAProjectWithoutGlassBoxIsLeftAlone() throws Exception {
    build();

    warmUp();
    Files.setPosixFilePermissions(source, PosixFilePermissions.fromString("---------"));
    OpenedCopies.Result run = OpenedCopies.testClasspath(project, glassBoxClasspath());

    assertNotNull("the sources were hashed by the warm-up", run.warning());
  }

  public void testAClosedProjectIsNotWarmedUp() throws Exception {
    withoutTheProjectsOwnWarmUp();
    build();
    usesGlassBox();

    CompletableFuture<Void> warmUp = new FingerprintWarmUp(closing(0)).schedule();
    Files.setPosixFilePermissions(source, PosixFilePermissions.fromString("---------"));
    OpenedCopies.Result run = OpenedCopies.testClasspath(project, glassBoxClasspath());

    assertTrue(warmUp.isDone());
    assertNotNull("the sources were hashed by the warm-up", run.warning());
  }

  public void testAProjectClosedWhileTheWarmUpStartsIsLeftAlone() throws Exception {
    withoutTheProjectsOwnWarmUp();
    build();
    usesGlassBox();

    // Closed while it reads the modules, or before it hashes the first project: it stops there.
    for (int open = 1; open <= 2; open++) {
      PlatformTestUtil.waitForFuture(
          new FingerprintWarmUp(closing(open)).schedule(), TimeUnit.SECONDS.toMillis(30));
    }
    Files.setPosixFilePermissions(source, PosixFilePermissions.fromString("---------"));
    OpenedCopies.Result run = OpenedCopies.testClasspath(project, glassBoxClasspath());

    assertNotNull("the sources were hashed by the warm-up", run.warning());
  }

  /** The roots change below warms up nothing on its own: only the warm-up under test runs. */
  private void withoutTheProjectsOwnWarmUp() {
    ServiceContainerUtil.replaceService(
        getProject(),
        FingerprintWarmUp.class,
        new FingerprintWarmUp(closing(0)),
        getTestRootDisposable());
  }

  /** The test's project, closed once {@code open} calls asked whether it is. */
  private Project closing(int open) {
    Project real = getProject();
    AtomicInteger asked = new AtomicInteger();
    return (Project)
        Proxy.newProxyInstance(
            Project.class.getClassLoader(),
            new Class<?>[] {Project.class},
            (proxy, method, args) -> {
              if (method.getName().equals("isDisposed")) {
                return asked.getAndIncrement() >= open;
              }
              if (method.getName().equals("dispose")) {
                return null;
              }
              try {
                return method.invoke(real, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
            });
  }

  private void warmUp() throws Exception {
    // The test runs on the UI thread: wait while dispatching its events, so the read action of
    // the warm-up is never stuck behind a blocked UI thread.
    PlatformTestUtil.waitForFuture(
        getProject().getService(FingerprintWarmUp.class).schedule(), TimeUnit.SECONDS.toMillis(30));
  }

  /** The module has GlassBox's annotations on its classpath, as a project that uses it. */
  private void usesGlassBox() throws IOException {
    Path classes = glassBoxClasses();
    // A root the file system has not seen yet is not on the module's classpath.
    LocalFileSystem.getInstance().refreshAndFindFileByNioFile(classes);
    ModuleRootModificationUtil.addModuleLibrary(
        getModule(), "glassbox", List.of(VfsUtilCore.pathToUrl(classes.toString())), List.of());
  }

  private Path glassBoxClasses() throws IOException {
    Path classes = project.resolve("lib/classes");
    Files.createDirectories(classes.resolve("com/macstab/glassbox"));
    Files.writeString(classes.resolve("com/macstab/glassbox/GlassBox.class"), "class");
    return classes;
  }

  /** What the run's classpath holds: GlassBox's annotations, wherever the module's came from. */
  private List<Path> glassBoxClasspath() throws IOException {
    JavaParameters parameters = new JavaParameters();
    parameters.getClassPath().add(glassBoxClasses().toString());
    return parameters.getClassPath().getPathList().stream().map(Path::of).toList();
  }

  /** The opened classes of a build, with a marker fingerprinting the main sources now. */
  private void build() throws IOException {
    Path opened = project.resolve("build/glassbox/classes/main");
    Files.createDirectories(opened.resolve("a"));
    touch(Files.writeString(opened.resolve("a/Calc.class"), "class"), BUILD);
    Path workDir = project.resolve("build/glassbox");
    Files.write(workDir.resolve("policy.json"), POLICY);
    SourceFingerprint.Fingerprint fingerprint =
        SourceFingerprint.of(project, List.of(project.resolve("src/main/java")), POLICY);
    Files.writeString(
        workDir.resolve("opened-classes.location"),
        SourceFingerprint.write("build/glassbox/classes/main", fingerprint));
  }

  private static void touch(Path path, long millis) throws IOException {
    Files.setLastModifiedTime(path, FileTime.fromMillis(millis));
  }
}
