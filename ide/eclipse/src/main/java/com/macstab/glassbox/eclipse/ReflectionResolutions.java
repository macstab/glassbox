/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.IMarker;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.NullProgressMonitor;
import org.eclipse.core.runtime.Platform;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.PerformChangeOperation;
import org.eclipse.ltk.core.refactoring.RefactoringCore;
import org.eclipse.ui.IMarkerResolution;
import org.eclipse.ui.IMarkerResolutionGenerator2;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;
import com.macstab.glassbox.jdt.fixes.ReflectionUsages;

/** The rewrite of the reflective access a marker of {@link ReflectionMarkers} sits on. */
public final class ReflectionResolutions implements IMarkerResolutionGenerator2 {

  /** Creates the generator; Eclipse instantiates it. */
  public ReflectionResolutions() {}

  @Override
  public boolean hasResolutions(IMarker marker) {
    return true;
  }

  /**
   * The resolution, named from the marker's message. Eclipse asks for it while it builds a menu, on
   * the UI thread, for every marker shown; the rewrite (a parse with bindings, and the other files
   * it changes) is computed only when the resolution is chosen.
   */
  @Override
  public IMarkerResolution[] getResolutions(IMarker marker) {
    String label = ReflectionUsages.label(marker.getAttribute(IMarker.MESSAGE, ""));
    if (label == null
        || !(marker.getResource() instanceof IFile file)
        || !(JavaCore.create(file) instanceof ICompilationUnit)) {
      return new IMarkerResolution[0];
    }
    return new IMarkerResolution[] {resolution(label)};
  }

  /** The rewrite for the usage a marker sits on; none if the code has changed since. */
  private static @Nullable CompositeChange rewrite(IMarker marker, String label) {
    try {
      if (marker.getResource() instanceof IFile file
          && JavaCore.create(file) instanceof ICompilationUnit unit) {
        for (GlassBoxFixes.Fix fix :
            GlassBoxFixes.forReflection(
                JavaModelProject.parse(unit),
                unit.getSource(),
                marker.getAttribute(IMarker.CHAR_START, -1),
                new JavaModelProject(unit.getJavaProject()))) {
          if (fix.label().equals(label)) {
            return Proposals.change(fix);
          }
        }
      }
    } catch (CoreException e) {
      Platform.getLog(ReflectionResolutions.class).error("GlassBox: cannot read the usage", e);
    }
    return null;
  }

  /** Applies the change, undoable like a quick fix, and removes the marker it resolves. */
  private static IMarkerResolution resolution(String label) {
    return new IMarkerResolution() {
      @Override
      public String getLabel() {
        return label;
      }

      @Override
      public void run(IMarker marker) {
        NullProgressMonitor monitor = new NullProgressMonitor();
        CompositeChange change = rewrite(marker, label);
        if (change == null) {
          refreshOrDelete(marker, monitor);
          return;
        }
        change.initializeValidationData(monitor);
        PerformChangeOperation operation = new PerformChangeOperation(change);
        operation.setUndoManager(RefactoringCore.getUndoManager(), label);
        try {
          ResourcesPlugin.getWorkspace().run(operation, monitor);
          // The rewrite moved the other usages of the file: mark it anew, this one is gone.
          refreshOrDelete(marker, monitor);
        } catch (CoreException e) {
          // Not reached in the tests: it needs a change that fails after it was validated; the
          // checked
          // exception must be caught.
          Platform.getLog(ReflectionResolutions.class).error("GlassBox: cannot " + label, e);
        }
      }
    };
  }

  /**
   * Marks the file anew, or drops the marker if it is no Java unit. A stale marker goes this way.
   */
  private static void refreshOrDelete(IMarker marker, NullProgressMonitor monitor) {
    try {
      if (JavaCore.create(marker.getResource()) instanceof ICompilationUnit unit) {
        ReflectionMarkers.refresh(unit, monitor);
      } else {
        marker.delete();
      }
    } catch (CoreException e) {
      Platform.getLog(ReflectionResolutions.class).error("GlassBox: cannot refresh", e);
    }
  }
}
