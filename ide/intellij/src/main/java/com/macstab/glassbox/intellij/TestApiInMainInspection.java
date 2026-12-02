/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.psi.JavaElementVisitor;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiJavaCodeReferenceElement;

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
        || !com.intellij.openapi.roots.ProjectFileIndex.getInstance(holder.getProject())
            .isInSourceContent(file)) {
      return PsiElementVisitor.EMPTY_VISITOR;
    }
    return new JavaElementVisitor() {
      @Override
      public void visitReferenceElement(PsiJavaCodeReferenceElement reference) {
        super.visitReferenceElement(reference);
        if (reference.resolve() instanceof PsiClass type
            && type.getQualifiedName() != null
            && type.getQualifiedName().startsWith("com.macstab.glassbox.api.")
            && !(reference.getParent() instanceof com.intellij.psi.PsiImportStatement)) {
          holder.registerProblem(
              reference,
              "[GB0212] "
                  + type.getName()
                  + " is GlassBox's test API; it belongs in test code only",
              ProblemHighlightType.GENERIC_ERROR);
        }
      }
    };
  }
}
