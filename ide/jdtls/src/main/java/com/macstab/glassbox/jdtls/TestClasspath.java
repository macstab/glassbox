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

  static Map<String, Object> resolve(String projectName, List<String> classPaths)
      throws JavaModelException {
    IWorkspaceRoot root = ResourcesPlugin.getWorkspace().getRoot();
    IProject resource = root.getProject(projectName);
    IJavaProject project = JavaCore.create(resource);
    IPath location = resource.getLocation();
    if (!project.exists() || location == null) {
      return Map.of("classPaths", classPaths);
    }
    Set<Path> testOutputs =
        testOutputs(
            project.getRawClasspath(), project.getOutputLocation(), path -> locate(root, path));
    return patch(Path.of(location.toOSString()), testOutputs, classPaths);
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
   * The answer for a launch of the project at {@code location}: the classpath patched if it holds a
   * test output folder, else as computed.
   */
  static Map<String, Object> patch(Path location, Set<Path> testOutputs, List<String> classPaths) {
    List<Path> classpath = classPaths.stream().map(Path::of).toList();
    Path projectDir = OpenedCopies.projectDir(location);
    if (projectDir == null || classpath.stream().noneMatch(testOutputs::contains)) {
      return Map.of("classPaths", classPaths);
    }
    OpenedCopies.Result result = OpenedCopies.testClasspath(projectDir, classpath);
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("classPaths", result.classpath().stream().map(Path::toString).toList());
    if (result.warning() != null) {
      response.put("warning", result.warning());
    }
    return response;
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
