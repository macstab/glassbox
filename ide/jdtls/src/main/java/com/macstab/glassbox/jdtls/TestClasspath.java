/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.eclipse.core.resources.IProject;
import org.eclipse.core.resources.IWorkspaceRoot;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.JavaModelException;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.OpenedCopies;

/**
 * The classpath of a test launch of the Java language server's project: the opened copies of the
 * last Gradle or Maven build in front, for the Test Runner for Java, which runs the language
 * server's own output. Answers {@code classPaths}, with {@code warning} the GlassBox message when
 * the copies are missing or older than the code: the launch still starts, on the classpath as
 * computed, rather than not at all. A launch without the project's test output (a main class of
 * main code) is left alone.
 */
final class TestClasspath {

  private TestClasspath() {}

  static Map<String, Object> resolve(
      String projectName, List<String> classPaths, @Nullable List<String> modulePaths)
      throws JavaModelException {
    IWorkspaceRoot root = ResourcesPlugin.getWorkspace().getRoot();
    IProject resource = root.getProject(projectName);
    IJavaProject project = JavaCore.create(resource);
    IPath location = resource.getLocation();
    if (!project.exists() || location == null) {
      return unchanged(classPaths, modulePaths);
    }
    Set<Path> testOutputs =
        testOutputs(
            project.getRawClasspath(), project.getOutputLocation(), path -> locate(root, path));
    return patch(Path.of(location.toOSString()), testOutputs, classPaths, modulePaths);
  }

  /**
   * The output folders of the test source folders: the folder's own output, else the project's.
   *
   * @param entries the project's raw classpath
   * @param defaultOutput the project's output folder
   * @param locate the location on disk of a workspace path, {@code null} if it has none
   */
  static Set<Path> testOutputs(
      IClasspathEntry[] entries, IPath defaultOutput, Function<IPath, @Nullable Path> locate) {
    Set<Path> outputs = new HashSet<>();
    for (IClasspathEntry entry : entries) {
      if (entry.getEntryKind() != IClasspathEntry.CPE_SOURCE || !entry.isTest()) {
        continue;
      }
      IPath output = entry.getOutputLocation();
      @Nullable Path path = locate.apply(output == null ? defaultOutput : output);
      if (path != null) {
        outputs.add(path);
      }
    }
    return outputs;
  }

  /**
   * The answer for a launch of the project at {@code location}: each of the class path and the
   * module path (if the launch has one) patched if it holds a test output folder, else as computed.
   * {@code warning} is the first message of the two.
   */
  static Map<String, Object> patch(
      Path location,
      Set<Path> testOutputs,
      List<String> classPaths,
      @Nullable List<String> modulePaths) {
    Path projectDir = OpenedCopies.projectDir(location);
    OpenedCopies.Result classes = patched(projectDir, testOutputs, classPaths);
    OpenedCopies.Result modules =
        modulePaths == null ? null : patched(projectDir, testOutputs, modulePaths);
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("classPaths", strings(classes.classpath()));
    if (modules != null) {
      response.put("modulePaths", strings(modules.classpath()));
    }
    String warning = classes.warning() != null ? classes.warning() : warning(modules);
    if (warning != null) {
      response.put("warning", warning);
    }
    return response;
  }

  /** As {@link #patch(Path, Set, List, List)} for a launch on the class path alone. */
  static Map<String, Object> patch(Path location, Set<Path> testOutputs, List<String> classPaths) {
    return patch(location, testOutputs, classPaths, null);
  }

  private static OpenedCopies.Result patched(
      @Nullable Path projectDir, Set<Path> testOutputs, List<String> entries) {
    List<Path> classpath = entries.stream().map(Path::of).toList();
    if (projectDir == null || classpath.stream().noneMatch(testOutputs::contains)) {
      return new OpenedCopies.Result(classpath, null);
    }
    return OpenedCopies.testClasspath(projectDir, classpath);
  }

  private static @Nullable String warning(OpenedCopies.@Nullable Result result) {
    return result == null ? null : result.warning();
  }

  private static List<String> strings(List<Path> paths) {
    return paths.stream().map(Path::toString).toList();
  }

  private static Map<String, Object> unchanged(
      List<String> classPaths, @Nullable List<String> modulePaths) {
    return modulePaths == null
        ? Map.of("classPaths", classPaths)
        : Map.of("classPaths", classPaths, "modulePaths", modulePaths);
  }

  /** The location on disk of a workspace path: a project or a folder in one. */
  private static @Nullable Path locate(IWorkspaceRoot root, IPath path) {
    @Nullable IPath location =
        path.segmentCount() == 1
            ? root.getProject(path.segment(0)).getLocation()
            : root.getFolder(path).getLocation();
    return location == null ? null : Path.of(location.toOSString());
  }
}
