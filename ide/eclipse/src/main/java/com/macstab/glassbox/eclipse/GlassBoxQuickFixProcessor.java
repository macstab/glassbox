/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.compiler.IProblem;
import org.eclipse.jdt.ui.text.java.IInvocationContext;
import org.eclipse.jdt.ui.text.java.IJavaCompletionProposal;
import org.eclipse.jdt.ui.text.java.IProblemLocation;
import org.eclipse.jdt.ui.text.java.IQuickFixProcessor;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.GlassBoxProjects;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;

/**
 * Offers to open what a test cannot access, on the "not visible" problems of the Eclipse compiler:
 * {@code @GlassBox} in the main code, {@code @GlassBoxFor} for library classes.
 */
public final class GlassBoxQuickFixProcessor implements IQuickFixProcessor {

  /** The problems of an access GlassBox can open. */
  static final Set<Integer> NOT_VISIBLE =
      Set.of(
          IProblem.NotVisibleField,
          IProblem.NotVisibleMethod,
          IProblem.NotVisibleConstructor,
          IProblem.NotVisibleType,
          IProblem.NotVisibleConstructorInDefaultConstructor,
          IProblem.NotVisibleConstructorInImplicitConstructorCall);

  /** Creates the processor; Eclipse instantiates it. */
  public GlassBoxQuickFixProcessor() {}

  @Override
  public boolean hasCorrections(ICompilationUnit unit, int problemId) {
    return NOT_VISIBLE.contains(problemId)
        && JavaModelProject.isTest(unit)
        && GlassBoxProjects.usesGlassBox(unit.getJavaProject());
  }

  @Override
  public IJavaCompletionProposal[] getCorrections(
      IInvocationContext context, IProblemLocation[] locations) {
    ICompilationUnit unit = context.getCompilationUnit();
    if (!JavaModelProject.isTest(unit) || !GlassBoxProjects.usesGlassBox(unit.getJavaProject())) {
      return new IJavaCompletionProposal[0];
    }
    try {
      String source = unit.getSource();
      JavaModelProject project = new JavaModelProject(unit.getJavaProject());
      List<GlassBoxFixes.Fix> fixes = new ArrayList<>();
      for (IProblemLocation location : locations) {
        if (NOT_VISIBLE.contains(location.getProblemId())) {
          fixes.addAll(
              GlassBoxFixes.forAccessError(
                  context.getASTRoot(),
                  source,
                  location.getOffset(),
                  location.getLength(),
                  project));
        }
      }
      return Proposals.of(fixes);
    } catch (JavaModelException e) {
      return new IJavaCompletionProposal[0];
    }
  }
}
