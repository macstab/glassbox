/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;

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

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;

/** The rewrite of the reflective access a marker of {@link ReflectionMarkers} sits on. */
public final class ReflectionResolutions implements IMarkerResolutionGenerator2 {

  /** Creates the generator; Eclipse instantiates it. */
  public ReflectionResolutions() {}

  @Override
  public boolean hasResolutions(IMarker marker) {
    return true;
  }

  @Override
  public IMarkerResolution[] getResolutions(IMarker marker) {
    if (!(marker.getResource() instanceof IFile file)
        || !(JavaCore.create(file) instanceof ICompilationUnit unit)) {
      return new IMarkerResolution[0];
    }
    List<IMarkerResolution> resolutions = new ArrayList<>();
    try {
      for (GlassBoxFixes.Fix fix :
          GlassBoxFixes.forReflection(
              JavaModelProject.parse(unit),
              unit.getSource(),
              marker.getAttribute(IMarker.CHAR_START, -1),
              new JavaModelProject(unit.getJavaProject()))) {
        CompositeChange change = Proposals.change(fix);
        if (change != null) {
          resolutions.add(resolution(fix.label(), change));
        }
      }
    } catch (CoreException e) {
      return new IMarkerResolution[0];
    }
    return resolutions.toArray(IMarkerResolution[]::new);
  }

  /** Applies the change, undoable like a quick fix, and removes the marker it resolves. */
  private static IMarkerResolution resolution(String label, CompositeChange change) {
    return new IMarkerResolution() {
      @Override
      public String getLabel() {
        return label;
      }

      @Override
      public void run(IMarker marker) {
        NullProgressMonitor monitor = new NullProgressMonitor();
        change.initializeValidationData(monitor);
        PerformChangeOperation operation = new PerformChangeOperation(change);
        operation.setUndoManager(RefactoringCore.getUndoManager(), label);
        try {
          ResourcesPlugin.getWorkspace().run(operation, monitor);
          // The rewrite moved the other usages of the file: mark it anew, this one is gone.
          if (JavaCore.create(marker.getResource()) instanceof ICompilationUnit unit) {
            ReflectionMarkers.refresh(unit, monitor);
          } else {
            marker.delete();
          }
        } catch (CoreException e) {
          Platform.getLog(ReflectionResolutions.class).error("GlassBox: cannot " + label, e);
        }
      }
    };
  }
}
