/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.core.resources.IFolder;
import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.IWorkspaceRoot;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * The classpath of a test launch: patched with the opened copies, or left as the IDE computed it.
 */
class TestClasspathTest {

  private static final byte[] POLICY = "{\"format\":1}".getBytes(StandardCharsets.UTF_8);

  @TempDir Path dir;

  @Test
  void aLaunchWithTheTestOutputGetsTheFreshOpenedClassesInFront() throws Exception {
    Path project = project();
    Path opened = build(project);
    Path testOutput = project.resolve("bin/test");

    Map<String, Object> answer =
        TestClasspath.patch(project, Set.of(testOutput), strings(testOutput, annotation()));

    assertThat(answer).containsOnlyKeys("classPaths");
    assertThat(answer.get("classPaths")).isEqualTo(strings(opened, testOutput, annotation()));
  }

  @Test
  void missingOpenedClassesStillStartTheLaunchOnTheClasspathAsComputed() throws Exception {
    Path project = project();
    Path testOutput = project.resolve("bin/test");
    List<String> classpath = strings(testOutput, annotation());

    Map<String, Object> answer = TestClasspath.patch(project, Set.of(testOutput), classpath);

    assertThat(answer.get("classPaths")).isEqualTo(classpath);
    assertThat((String) answer.get("warning"))
        .startsWith("GlassBox: the opened classes of " + project + " are missing");
  }

  @Test
  void staleOpenedClassesStartTheLaunchOnTheClasspathAsComputedWithAWarning() throws Exception {
    Path project = project();
    build(project);
    Files.writeString(project.resolve("src/main/java/a/Calc.java"), "class Calc { int more; }");
    Path testOutput = project.resolve("bin/test");
    List<String> classpath = strings(testOutput, annotation());

    Map<String, Object> answer = TestClasspath.patch(project, Set.of(testOutput), classpath);

    assertThat(answer.get("classPaths")).isEqualTo(classpath);
    assertThat((String) answer.get("warning")).contains("are older than your code");
  }

  @Test
  void theModulePathOfAModularLaunchGetsTheOpenedClassesInFrontToo() throws Exception {
    Path project = project();
    Path opened = build(project);
    Path testOutput = project.resolve("bin/test");
    Path main = project.resolve("bin/main");

    Map<String, Object> answer =
        TestClasspath.patch(
            project, Set.of(testOutput), strings(main), strings(testOutput, annotation()));

    assertThat(answer).containsOnlyKeys("classPaths", "modulePaths");
    assertThat(answer.get("classPaths")).isEqualTo(strings(main));
    assertThat(answer.get("modulePaths")).isEqualTo(strings(opened, testOutput, annotation()));
  }

  @Test
  void aModulePathWithoutTheTestOutputIsLeftAlone() throws Exception {
    Path project = project();
    build(project);
    Path testOutput = project.resolve("bin/test");
    List<String> modulePath = strings(project.resolve("bin/main"), annotation());

    Map<String, Object> answer =
        TestClasspath.patch(project, Set.of(testOutput), strings(testOutput), modulePath);

    assertThat(answer.get("modulePaths")).isEqualTo(modulePath);
  }

  @Test
  void aLaunchWithoutTheTestOutputIsLeftAlone() throws Exception {
    Path project = project();
    build(project);
    List<String> classpath = strings(project.resolve("bin/main"), annotation());

    Map<String, Object> answer =
        TestClasspath.patch(project, Set.of(project.resolve("bin/test")), classpath);

    assertThat(answer).isEqualTo(Map.of("classPaths", classpath));
  }

  @Test
  void aLocationOutsideAGradleOrMavenProjectIsLeftAlone() {
    Path testOutput = dir.resolve("nowhere/bin/test");
    List<String> classpath = strings(testOutput, annotation());

    assertThat(TestClasspath.patch(dir.resolve("nowhere"), Set.of(testOutput), classpath))
        .isEqualTo(Map.of("classPaths", classpath));
  }

  @Test
  void aLaunchWithoutGlassBoxOnItsClasspathIsLeftAloneWithoutAWarning() throws Exception {
    Path project = project();
    Path testOutput = project.resolve("bin/test");
    List<String> classpath = strings(testOutput);

    Map<String, Object> answer = TestClasspath.patch(project, Set.of(testOutput), classpath);

    assertThat(answer).isEqualTo(Map.of("classPaths", classpath));
  }

  /** The launch of a project of the language server's workspace. */
  @Nested
  class InTheWorkspace {

    private final IWorkspaceRoot root = mock(IWorkspaceRoot.class);
    private final IProject resource = mock(IProject.class);
    private final IJavaProject javaProject = mock(IJavaProject.class);
    private MockedStatic<ResourcesPlugin> resources;
    private MockedStatic<JavaCore> javaCore;

    @BeforeEach
    void openWorkspace() {
      IWorkspace workspace = mock(IWorkspace.class);
      when(workspace.getRoot()).thenReturn(root);
      when(root.getProject("app")).thenReturn(resource);
      when(javaProject.exists()).thenReturn(true);
      resources = mockStatic(ResourcesPlugin.class);
      resources.when(ResourcesPlugin::getWorkspace).thenReturn(workspace);
      javaCore = mockStatic(JavaCore.class);
      javaCore.when(() -> JavaCore.create(resource)).thenReturn(javaProject);
    }

    @AfterEach
    void closeWorkspace() {
      javaCore.close();
      resources.close();
    }

    @Test
    void itsTestOutputsAreFoundOnDiskForTheLaunch() throws Exception {
      Path project = project();
      Path testOutput = project.resolve("bin/test");
      when(resource.getLocation()).thenReturn(IPath.fromOSString(project.toString()));
      IFolder folder = mock(IFolder.class);
      when(folder.getLocation()).thenReturn(IPath.fromOSString(testOutput.toString()));
      when(root.getFolder(IPath.fromOSString("/app/bin/test"))).thenReturn(folder);
      when(root.getFolder(IPath.fromOSString("/app/gone"))).thenReturn(mock(IFolder.class));
      // A test folder without an output of its own compiles into the project's: here the project.
      when(javaProject.getOutputLocation()).thenReturn(IPath.fromOSString("/app"));
      when(javaProject.getRawClasspath())
          .thenReturn(
              new IClasspathEntry[] {
                source("/app/bin/test", true), source(null, true), source("/app/gone", true)
              });

      for (Path output : List.of(testOutput, project)) {
        Map<String, Object> answer =
            TestClasspath.resolve("app", strings(output, annotation()), null);

        assertThat(answer.get("classPaths")).isEqualTo(strings(output, annotation()));
        assertThat((String) answer.get("warning"))
            .startsWith("GlassBox: the opened classes of " + project + " are missing");
      }
    }

    @Test
    void withoutALocationOnDiskItKeepsTheLaunchPaths() throws Exception {
      assertThat(TestClasspath.resolve("app", List.of("/a.jar"), List.of("/m.jar")))
          .isEqualTo(Map.of("classPaths", List.of("/a.jar"), "modulePaths", List.of("/m.jar")));
    }
  }

  @Test
  void theTestOutputsAreTheOutputFoldersOfTheTestSourceFolders() {
    IClasspathEntry test = source("/demo/bin-test", true);
    IClasspathEntry testWithProjectOutput = source(null, true);
    IClasspathEntry main = source("/demo/bin-main", false);
    IClasspathEntry library = entry(IClasspathEntry.CPE_LIBRARY, null, true);

    Set<Path> outputs =
        TestClasspath.testOutputs(
            new IClasspathEntry[] {test, testWithProjectOutput, main, library},
            IPath.fromOSString("/demo/bin"),
            path -> Path.of(path.toString()));

    assertThat(outputs).containsExactlyInAnyOrder(Path.of("/demo/bin-test"), Path.of("/demo/bin"));
  }

  @Test
  void anOutputFolderWithoutALocationOnDiskIsLeftOut() {
    IClasspathEntry test = source("/demo/bin-test", true);

    assertThat(
            TestClasspath.testOutputs(
                new IClasspathEntry[] {test}, IPath.fromOSString("/demo/bin"), path -> null))
        .isEmpty();
  }

  /** A classpath entry as the Java model hands it out; the real one needs a running workspace. */
  private static IClasspathEntry entry(int kind, String output, boolean test) {
    return (IClasspathEntry)
        Proxy.newProxyInstance(
            TestClasspathTest.class.getClassLoader(),
            new Class<?>[] {IClasspathEntry.class},
            (proxy, method, args) ->
                switch (method.getName()) {
                  case "getEntryKind" -> kind;
                  case "isTest" -> test;
                  case "getOutputLocation" -> output == null ? null : IPath.fromOSString(output);
                  default -> throw new UnsupportedOperationException(method.getName());
                });
  }

  private static IClasspathEntry source(String output, boolean test) {
    return entry(IClasspathEntry.CPE_SOURCE, output, test);
  }

  private Path project() throws IOException {
    Path project = dir.resolve("app");
    Files.createDirectories(project.resolve("src/main/java/a"));
    Files.writeString(project.resolve("build.gradle.kts"), "");
    Files.writeString(project.resolve("src/main/java/a/Calc.java"), "class Calc {}");
    return project;
  }

  /** The opened classes of a Gradle build, with a marker fingerprinting the main sources now. */
  private Path build(Path project) throws IOException {
    Path opened = project.resolve("build/glassbox/classes/main");
    Path workDir = project.resolve("build/glassbox");
    Files.createDirectories(opened.resolve("a"));
    Files.writeString(opened.resolve("a/Calc.class"), "class");
    Files.write(workDir.resolve("policy.json"), POLICY);
    Files.writeString(
        workDir.resolve("opened-classes.location"),
        SourceFingerprint.write(
            "build/glassbox/classes/main",
            SourceFingerprint.of(project, List.of(project.resolve("src/main/java")), POLICY)));
    return opened;
  }

  private Path annotation() {
    return dir.resolve("m2/glassbox-annotation-1.0.0.jar");
  }

  private static List<String> strings(Path... paths) {
    return Arrays.stream(paths).map(Path::toString).toList();
  }
}
