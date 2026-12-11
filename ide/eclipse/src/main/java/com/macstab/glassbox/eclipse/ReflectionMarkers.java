/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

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

  /**
   * Replaces the markers of the workspace with those of its test code now.
   *
   * @param monitor reports progress and cancellation
   * @return how many markers there are
   * @throws CoreException if a resource or the Java model cannot be read or marked
   */
  static int find(IProgressMonitor monitor) throws CoreException {
    IWorkspace workspace = ResourcesPlugin.getWorkspace();
    IWorkspaceRoot root = workspace.getRoot();
    int[] count = {0};
    workspace.run(
        inner -> {
          root.deleteMarkers(TYPE, false, IResource.DEPTH_INFINITE);
          for (IJavaProject project : JavaCore.create(root).getJavaProjects()) {
            for (ICompilationUnit unit : ReflectionUsages.testUnits(project)) {
              if (monitor.isCanceled()) {
                throw new OperationCanceledException();
              }
              count[0] += mark(unit, monitor);
            }
          }
        },
        root,
        IWorkspace.AVOID_UPDATE,
        monitor);
    return count[0];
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

  private static int mark(ICompilationUnit unit, IProgressMonitor monitor) throws CoreException {
    String source = unit.getSource();
    IResource resource = unit.getResource();
    if (source == null || resource == null || !ReflectionUsages.mayContain(source)) {
      return 0;
    }
    CompilationUnit ast = JavaModelProject.parse(unit, monitor);
    var usages = ReflectionUsages.in(ast, source, new JavaModelProject(unit.getJavaProject()));
    for (ReflectionUsages.Usage usage : usages) {
      resource.createMarker(
          TYPE,
          Map.of(
              IMarker.MESSAGE, usage.message(),
              IMarker.SEVERITY, IMarker.SEVERITY_INFO,
              IMarker.CHAR_START, usage.offset(),
              IMarker.CHAR_END, usage.offset() + usage.length(),
              IMarker.LINE_NUMBER, ast.getLineNumber(usage.offset())));
    }
    return usages.size();
  }
}
