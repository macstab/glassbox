/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiLocalVariable;
import com.intellij.psi.PsiMethodCallExpression;

/**
 * Reports reflective access to private members in test code that GlassBox turns into plain Java,
 * with the fix (also for the whole file or project, from the inspection results).
 */
public final class ReflectionInspection extends LocalInspectionTool {

  /** Creates the inspection; the platform instantiates it. */
  public ReflectionInspection() {}

  @Override
  public PsiElementVisitor buildVisitor(ProblemsHolder holder, boolean isOnTheFly) {
    if (!GlassBoxErrorFilter.isTestCode(holder.getFile())
        || !GlassBoxModules.uses(holder.getFile())) {
      return PsiElementVisitor.EMPTY_VISITOR;
    }
    return new JavaElementVisitor() {
      @Override
      public void visitMethodCallExpression(PsiMethodCallExpression call) {
        super.visitMethodCallExpression(call);
        // The JDK pattern is reported once, at the lookup; its uses belong to it.
        boolean use =
            call.getMethodExpression().getQualifierExpression()
                    instanceof com.intellij.psi.PsiReferenceExpression reference
                && reference.resolve() instanceof PsiLocalVariable variable
                && variable.getType() instanceof PsiClassType type
                && type.resolve() instanceof PsiClass owner
                && owner.getQualifiedName() != null
                && ReflectionRewriter.isHandle(owner.getQualifiedName());
        if (use) {
          return;
        }
        ReflectionRewriter.Rewrite rewrite = ReplaceReflectionAction.offered(call);
        if (rewrite != null) {
          holder.registerProblem(
              call,
              "Reflective access to "
                  + OpenFix.describe(rewrite.targets().get(0))
                  + "; GlassBox turns it into plain Java that the compiler checks",
              ProblemHighlightType.WEAK_WARNING,
              LocalQuickFix.from(new ReplaceReflectionAction()));
        }
      }
    };
  }
}
