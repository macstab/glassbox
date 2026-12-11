/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.ui.text.java.IInvocationContext;
import org.eclipse.jdt.ui.text.java.IJavaCompletionProposal;
import org.eclipse.jdt.ui.text.java.IProblemLocation;
import org.eclipse.jdt.ui.text.java.IQuickAssistProcessor;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;

/** Offers, on reflective access in test code, to replace it with plain Java (Ctrl+1). */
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
    if (!JavaModelProject.isTest(unit)) {
      return new IJavaCompletionProposal[0];
    }
    try {
      // On a marker of GlassBox: Find Reflection Usages its resolution is the same rewrite.
      if (ReflectionMarkers.covers(unit, context.getSelectionOffset())) {
        return new IJavaCompletionProposal[0];
      }
      return Proposals.of(
          GlassBoxFixes.forReflection(
              context.getASTRoot(),
              unit.getSource(),
              context.getSelectionOffset(),
              new JavaModelProject(unit.getJavaProject())));
    } catch (CoreException e) {
      return new IJavaCompletionProposal[0];
    }
  }
}
