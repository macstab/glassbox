/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.ui.ISharedImages;
import org.eclipse.jdt.ui.JavaUI;
import org.eclipse.jdt.ui.text.java.IJavaCompletionProposal;
import org.eclipse.jdt.ui.text.java.correction.ChangeCorrectionProposal;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITextOperationTarget;
import org.eclipse.jface.text.ITextViewer;
import org.eclipse.jface.text.link.LinkedModeModel;
import org.eclipse.jface.text.link.LinkedModeUI;
import org.eclipse.jface.text.link.LinkedPosition;
import org.eclipse.jface.text.link.LinkedPositionGroup;
import org.eclipse.ltk.core.refactoring.CompositeChange;
import org.eclipse.ltk.core.refactoring.TextFileChange;
import org.eclipse.swt.graphics.Image;
import org.eclipse.swt.graphics.Point;
import org.eclipse.ui.IEditorPart;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.texteditor.link.EditorLinkedModeUI;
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
        proposals.add(
            fix.placeholders().isEmpty()
                ? new ChangeCorrectionProposal(fix.label(), change, RELEVANCE, image())
                : new PlaceholderProposal(fix, change));
      }
    }
    return proposals.toArray(IJavaCompletionProposal[]::new);
  }

  /** The change of every unit a fix names, or {@code null} if one of them is not a file. */
  static @Nullable CompositeChange change(GlassBoxFixes.Fix fix) {
    CompositeChange change = new CompositeChange(fix.label());
    for (GlassBoxFixes.Change part : fix.changes()) {
      // The unit is always a file in the workspace today, also a working copy; JDT documents the
      // resource as nullable, so a unit without one gets no proposal instead of throwing.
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

  /**
   * A proposal that leaves empty values for the author to fill: applied, the editor enters linked
   * mode on them, the caret in the first, Tab to the next, like a template.
   */
  static final class PlaceholderProposal extends ChangeCorrectionProposal {
    private final List<Integer> placeholders;

    PlaceholderProposal(GlassBoxFixes.Fix fix, CompositeChange change) {
      super(fix.label(), change, RELEVANCE, image());
      this.placeholders = fix.placeholders();
    }

    @Override
    protected void performChange(IEditorPart editor, IDocument document) throws CoreException {
      super.performChange(editor, document);
      if (editor == null
          || !(editor.getAdapter(ITextOperationTarget.class) instanceof ITextViewer viewer)
          || viewer.getDocument() != document) {
        return;
      }
      try {
        LinkedModeModel model = new LinkedModeModel();
        for (int i = 0; i < placeholders.size(); i++) {
          LinkedPositionGroup group = new LinkedPositionGroup();
          group.addPosition(new LinkedPosition(document, placeholders.get(i), 0, i));
          model.addGroup(group);
        }
        model.forceInstall();
        LinkedModeUI ui = new EditorLinkedModeUI(model, viewer);
        // Leaving linked mode puts the caret after the last value's closing quote.
        ui.setExitPosition(
            viewer, placeholders.get(placeholders.size() - 1) + 1, 0, Integer.MAX_VALUE);
        ui.enter();
      } catch (BadLocationException e) {
        // The document changed under the proposal: the values are there, only without linked mode.
      }
    }

    @Override
    public Point getSelection(IDocument document) {
      return new Point(placeholders.get(0), 0);
    }
  }

  /** The annotation icon; none without a workbench, as in a headless build. */
  private static @Nullable Image image() {
    return PlatformUI.isWorkbenchRunning()
        ? JavaUI.getSharedImages().getImage(ISharedImages.IMG_OBJS_ANNOTATION)
        : null;
  }
}
