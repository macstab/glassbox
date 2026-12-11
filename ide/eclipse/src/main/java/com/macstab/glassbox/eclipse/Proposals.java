/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.ui.ISharedImages;
import org.eclipse.jdt.ui.JavaUI;
import org.eclipse.jdt.ui.text.java.IJavaCompletionProposal;
import org.eclipse.jdt.ui.text.java.correction.ChangeCorrectionProposal;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.TextFileChange;
import org.eclipse.swt.graphics.Image;
import org.eclipse.ui.PlatformUI;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;

/** Turns the fixes of the core into Eclipse proposals; applying one changes every unit it names. */
final class Proposals {

  /** Above Eclipse's own "change visibility" proposals: GlassBox keeps the main code private. */
  private static final int RELEVANCE = 12;

  private Proposals() {}

  static IJavaCompletionProposal[] of(List<GlassBoxFixes.Fix> fixes) {
    List<IJavaCompletionProposal> proposals = new ArrayList<>();
    for (GlassBoxFixes.Fix fix : fixes) {
      CompositeChange change = change(fix);
      if (change != null) {
        proposals.add(new ChangeCorrectionProposal(fix.label(), change, RELEVANCE, image()));
      }
    }
    return proposals.toArray(IJavaCompletionProposal[]::new);
  }

  /** The change of every unit a fix names, or {@code null} if one of them is not a file. */
  static @Nullable CompositeChange change(GlassBoxFixes.Fix fix) {
    CompositeChange change = new CompositeChange(fix.label());
    for (GlassBoxFixes.Change part : fix.changes()) {
      if (!(part.unit().getJavaElement() instanceof ICompilationUnit unit)
          || !(unit.getResource() instanceof IFile file)) {
        return null;
      }
      TextFileChange text = new TextFileChange(unit.getElementName(), file);
      text.setEdit(part.edit());
      change.add(text);
    }
    return change;
  }

  /** The annotation icon; none without a workbench, as in a headless build. */
  private static @Nullable Image image() {
    return PlatformUI.isWorkbenchRunning()
        ? JavaUI.getSharedImages().getImage(ISharedImages.IMG_OBJS_ANNOTATION)
        : null;
  }
}
