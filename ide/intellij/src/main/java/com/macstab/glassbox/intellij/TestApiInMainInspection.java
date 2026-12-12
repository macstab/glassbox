/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiImportStatement;
import com.intellij.psi.PsiJavaCodeReferenceElement;
import com.intellij.psi.PsiReferenceExpression;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.TestApi;

/**
 * GB0212: the test API ({@code com.macstab.glassbox.api}, {@code @GlassBoxFor}) is for test code
 * only. In main code it would ship with the product and open nothing.
 */
public final class TestApiInMainInspection extends LocalInspectionTool {

  /** Creates the inspection; the platform instantiates it. */
  public TestApiInMainInspection() {}

  @Override
  public PsiElementVisitor buildVisitor(ProblemsHolder holder, boolean isOnTheFly) {
    var file = holder.getFile().getOriginalFile().getVirtualFile();
    if (file == null
        || GlassBoxErrorFilter.isTestCode(holder.getFile())
        || !ProjectFileIndex.getInstance(holder.getProject()).isInSourceContent(file)) {
      return PsiElementVisitor.EMPTY_VISITOR;
    }
    return new JavaElementVisitor() {
      @Override
      public void visitReferenceElement(PsiJavaCodeReferenceElement reference) {
        super.visitReferenceElement(reference);
        check(reference);
      }

      @Override
      public void visitReferenceExpression(PsiReferenceExpression expression) {
        super.visitReferenceExpression(expression);
        check(expression);
      }

      private void check(PsiJavaCodeReferenceElement reference) {
        if (reference.resolve() instanceof PsiClass type
            && type.getQualifiedName() != null
            && TestApi.isTestApi(type.getQualifiedName())
            && !(reference.getParent() instanceof PsiImportStatement)
            && !(reference.getParent() instanceof PsiJavaCodeReferenceElement outer
                && outer.resolve() instanceof PsiClass nested
                && nested.getQualifiedName() != null
                && TestApi.isTestApi(nested.getQualifiedName()))) {
          // A qualified name of a nested type counts once, as in the compiler plugin.
          Severity severity = OpenedMembers.policy(reference).severityOf(RuleId.GB0212);
          if (severity != Severity.NONE) {
            Diagnostic diagnostic =
                new Diagnostic(RuleId.GB0212, severity, type.getQualifiedName(), TestApi.message());
            holder.registerProblem(
                reference, diagnostic.format(), DeclarationInspection.type(diagnostic));
          }
        }
      }
    };
  }
}
