/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.ui.text.java.ContentAssistInvocationContext;
import org.eclipse.jdt.ui.text.java.IJavaCompletionProposalComputer;
import org.eclipse.jdt.ui.text.java.JavaContentAssistInvocationContext;
import org.eclipse.jface.text.contentassist.CompletionProposal;
import org.eclipse.jface.text.contentassist.ICompletionProposal;
import org.eclipse.jface.text.contentassist.IContextInformation;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.jdt.fixes.AnnotationCompletions;
import com.macstab.glassbox.jdt.fixes.GlassBoxParticipant;
import com.macstab.glassbox.rules.Policy;

/**
 * Content assist inside the arguments of GlassBox's own annotations: the conflicts for {@code
 * accept}, the risks of {@code @GlassBoxAudit} and the versions for {@code until}, which Java's own
 * proposals know no better than a string or a constant of any type. The proposals come from {@code
 * glassbox-jdt-fixes}, the same as in the Java language server of VS Code.
 */
public final class AnnotationProposals implements IJavaCompletionProposalComputer {

  /** Creates the computer; Eclipse instantiates it. */
  public AnnotationProposals() {}

  @Override
  public void sessionStarted() {}

  @Override
  public List<ICompletionProposal> computeCompletionProposals(
      ContentAssistInvocationContext context, IProgressMonitor monitor) {
    if (!(context instanceof JavaContentAssistInvocationContext java)
        || java.getDocument() == null) {
      return List.of();
    }
    ICompilationUnit unit = java.getCompilationUnit();
    Policy policy = unit == null ? Policy.defaults() : GlassBoxParticipant.policy(unit);
    return proposals(java.getDocument().get(), context.getInvocationOffset(), policy);
  }

  /**
   * The proposals at an offset of a source text.
   *
   * @param source the text of the unit
   * @param offset the cursor's offset
   * @param policy the project's policy
   * @return the proposals, each replacing the text typed so far
   */
  static List<ICompletionProposal> proposals(String source, int offset, Policy policy) {
    AnnotationCompletions.Completions completions =
        AnnotationCompletions.at(source, offset, policy);
    List<ICompletionProposal> result = new ArrayList<>();
    for (AnnotationCompletions.Item item : completions.items()) {
      result.add(
          new CompletionProposal(
              item.text(),
              completions.replaceStart(),
              offset - completions.replaceStart(),
              item.text().length(),
              null,
              item.label(),
              null,
              null));
    }
    return result;
  }

  @Override
  public List<IContextInformation> computeContextInformation(
      ContentAssistInvocationContext context, IProgressMonitor monitor) {
    return List.of();
  }

  @Override
  public @Nullable String getErrorMessage() {
    return null;
  }

  @Override
  public void sessionEnded() {}
}
