/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.ui.text.java.IInvocationContext;
import org.eclipse.jdt.ui.text.java.IJavaCompletionProposal;
import org.eclipse.jdt.ui.text.java.IProblemLocation;
import org.eclipse.jdt.ui.text.java.IQuickAssistProcessor;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.GlassBoxParticipant;
import com.macstab.glassbox.jdt.fixes.GlassBoxProjects;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;

/**
 * Offers, on a GlassBox declaration that lacks what its conflicts or the project's policy require,
 * to add the missing attributes, on an element that {@code @GlassBox} opens to add an optional
 * {@code @GlassBoxAudit}, and, on reflective access in test code, to replace it with plain Java
 * (Ctrl+1).
 */
public final class GlassBoxQuickAssistProcessor implements IQuickAssistProcessor {

  /** Creates the processor; Eclipse instantiates it. */
  public GlassBoxQuickAssistProcessor() {}

  @Override
  public boolean hasAssists(IInvocationContext context) {
    return getAssists(context, new IProblemLocation[0]).length > 0;
  }

  @Override
  public IJavaCompletionProposal[] getAssists(
      IInvocationContext context, IProblemLocation[] locations) {
    ICompilationUnit unit = context.getCompilationUnit();
    try {
      List<GlassBoxFixes.Fix> fixes =
          new ArrayList<>(
              GlassBoxFixes.forMissingAttributes(
                  context.getASTRoot(),
                  context.getSelectionOffset(),
                  GlassBoxParticipant.policy(unit)));
      // Optional: @GlassBoxAudit on an element that @GlassBox opens, in its header, in main code.
      if (!JavaModelProject.isTest(unit)) {
        fixes.addAll(
            GlassBoxFixes.forAudit(
                context.getASTRoot(), unit.getSource(), context.getSelectionOffset()));
      }
      // On a marker of GlassBox: Find Reflection Usages its resolution is the same rewrite.
      if (JavaModelProject.isTest(unit)
          && GlassBoxProjects.usesGlassBox(unit.getJavaProject())
          && !ReflectionMarkers.covers(unit, context.getSelectionOffset())) {
        fixes.addAll(
            GlassBoxFixes.forReflection(
                context.getASTRoot(),
                unit.getSource(),
                context.getSelectionOffset(),
                new JavaModelProject(unit.getJavaProject())));
      }
      return Proposals.of(fixes);
    } catch (CoreException e) {
      return new IJavaCompletionProposal[0];
    }
  }
}
