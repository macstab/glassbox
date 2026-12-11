/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
    List<Path> mainSources = new ArrayList<>();
    Set<Path> testOutputs = new HashSet<>();
    for (IClasspathEntry entry : project.getRawClasspath()) {
      if (entry.getEntryKind() != IClasspathEntry.CPE_SOURCE) {
        continue;
      }
      if (entry.isTest()) {
        IPath output = entry.getOutputLocation();
        add(testOutputs, root, output == null ? project.getOutputLocation() : output);
      } else {
        add(mainSources, root, entry.getPath());
      }
    }
    List<Path> classpath = classPaths.stream().map(Path::of).toList();
    Path projectDir = OpenedCopies.projectDir(Path.of(location.toOSString()));
    if (projectDir == null || classpath.stream().noneMatch(testOutputs::contains)) {
      return Map.of("classPaths", classPaths);
    }
    OpenedCopies.Result result = OpenedCopies.testClasspath(projectDir, mainSources, classpath);
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("classPaths", result.classpath().stream().map(Path::toString).toList());
    if (result.warning() != null) {
      response.put("warning", result.warning());
    }
    return response;
  }

  /** Adds the location on disk of a workspace path: a project or a folder in one. */
  private static void add(Collection<Path> paths, IWorkspaceRoot root, IPath path) {
    @Nullable IPath location =
        path.segmentCount() == 1
            ? root.getProject(path.segment(0)).getLocation()
            : root.getFolder(path).getLocation();
    if (location != null) {
      paths.add(Path.of(location.toOSString()));
    }
  }
}
