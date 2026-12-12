/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.IResource;
import org.eclipse.core.resources.IWorkspace;
import org.eclipse.core.resources.IWorkspaceRoot;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.CompilationUnit;

import com.macstab.glassbox.jdt.fixes.GlassBoxProjects;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;
import com.macstab.glassbox.jdt.fixes.ReflectionUsages;

/**
 * The problem markers of "GlassBox: Find Reflection Usages": one on each reflective access in the
 * test code of the workspace that the rewrite replaces ({@link ReflectionUsages}), resolved by
 * {@link ReflectionResolutions}.
 */
final class ReflectionMarkers {

  /** The marker type, declared in {@code plugin.xml}. */
  static final String TYPE = "com.macstab.glassbox.eclipse.reflection";

  private ReflectionMarkers() {}

  /** The marker of one reflective access: where it sits and what it says. */
  private record Found(IResource resource, Map<String, Object> attributes) {}

  /**
   * Replaces the markers of the workspace with those of its test code now. The parsing of the test
   * code holds no workspace lock; only the replacing of the markers does, briefly.
   *
   * @param monitor reports progress and cancellation
   * @return how many markers there are
   * @throws CoreException if a resource or the Java model cannot be read or marked
   */
  static int find(IProgressMonitor monitor) throws CoreException {
    IWorkspace workspace = ResourcesPlugin.getWorkspace();
    IWorkspaceRoot root = workspace.getRoot();
    List<Found> found = new ArrayList<>();
    for (IJavaProject project : JavaCore.create(root).getJavaProjects()) {
      if (!GlassBoxProjects.usesGlassBox(project)) {
        continue;
      }
      for (ICompilationUnit unit : ReflectionUsages.testUnits(project)) {
        if (monitor.isCanceled()) {
          throw new OperationCanceledException();
        }
        found.addAll(usages(unit, monitor));
      }
    }
    workspace.run(
        inner -> {
          root.deleteMarkers(TYPE, false, IResource.DEPTH_INFINITE);
          for (Found usage : found) {
            usage.resource().createMarker(TYPE, usage.attributes());
          }
        },
        root,
        IWorkspace.AVOID_UPDATE,
        monitor);
    return found.size();
  }

  /**
   * Replaces the markers of one unit with the reflective access it holds now: after a rewrite the
   * offsets of the others have moved, and a closed file never updates them on its own.
   *
   * @param unit the unit that changed
   * @param monitor reports progress
   * @throws CoreException if the unit cannot be read or marked
   */
  static void refresh(ICompilationUnit unit, IProgressMonitor monitor) throws CoreException {
    List<Found> found = usages(unit, monitor);
    IResource resource = unit.getResource();
    if (resource == null) {
      return;
    }
    ResourcesPlugin.getWorkspace()
        .run(
            inner -> {
              resource.deleteMarkers(TYPE, false, IResource.DEPTH_ZERO);
              for (Found usage : found) {
                usage.resource().createMarker(TYPE, usage.attributes());
              }
            },
            resource,
            IWorkspace.AVOID_UPDATE,
            monitor);
  }

  /**
   * Tells whether a marker of this type covers a place, where its resolution is the rewrite.
   *
   * @param unit the unit
   * @param offset the place
   * @return {@code true} if a marker covers it
   * @throws CoreException if the markers cannot be read
   */
  static boolean covers(ICompilationUnit unit, int offset) throws CoreException {
    IResource resource = unit.getResource();
    if (resource == null || !resource.exists()) {
      return false;
    }
    for (IMarker marker : resource.findMarkers(TYPE, false, IResource.DEPTH_ZERO)) {
      if (marker.getAttribute(IMarker.CHAR_START, -1) <= offset
          && offset <= marker.getAttribute(IMarker.CHAR_END, -1)) {
        return true;
      }
    }
    return false;
  }

  private static List<Found> usages(ICompilationUnit unit, IProgressMonitor monitor)
      throws CoreException {
    String source = unit.getSource();
    IResource resource = unit.getResource();
    if (source == null || resource == null || !ReflectionUsages.mayContain(source)) {
      return List.of();
    }
    CompilationUnit ast = JavaModelProject.parse(unit, monitor);
    List<Found> found = new ArrayList<>();
    for (ReflectionUsages.Usage usage :
        ReflectionUsages.in(ast, source, new JavaModelProject(unit.getJavaProject()))) {
      found.add(
          new Found(
              resource,
              Map.of(
                  IMarker.MESSAGE, usage.message(),
                  IMarker.SEVERITY, IMarker.SEVERITY_INFO,
                  IMarker.CHAR_START, usage.offset(),
                  IMarker.CHAR_END, usage.offset() + usage.length(),
                  IMarker.LINE_NUMBER, ast.getLineNumber(usage.offset()))));
    }
    return found;
  }
}
