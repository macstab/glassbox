/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.ExceptionUtil;
import com.intellij.java.codeserver.highlighting.errors.JavaCompilationError;
import com.intellij.java.codeserver.highlighting.errors.JavaErrorKinds;
import com.intellij.java.codeserver.highlighting.errors.JavaMismatchedCallContext;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.psi.JavaResolveResult;
import com.intellij.psi.PsiCallExpression;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiExpressionList;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiMethodReferenceExpression;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.infos.MethodCandidateInfo;

/**
 * Runs the checks IntelliJ skips for a call or creation whose target it finds inaccessible, when
 * {@link GlassBoxErrorFilter} hides that access error because GlassBox opens the target or, for a
 * method selected from an inaccessible class, that class: the arguments must fit the parameters,
 * and a method's checked exceptions must be handled. Without them the editor would show such a call
 * as clean while javac rejects it. A creation keeps its exception check in IntelliJ, so only its
 * arguments are checked here.
 */
public final class OpenedCallChecks implements Annotator {

  /** Creates the annotator; the platform instantiates it. */
  public OpenedCallChecks() {}

  @Override
  public void annotate(PsiElement element, AnnotationHolder holder) {
    if (element instanceof PsiMethodReferenceExpression reference) {
      annotate(reference, holder);
    } else if (element instanceof PsiCallExpression call) {
      annotate(call, holder);
    }
  }

  private static void annotate(PsiCallExpression call, AnnotationHolder holder) {
    PsiExpressionList arguments = call.getArgumentList();
    if (arguments == null
        || !(call.resolveMethodGenerics() instanceof MethodCandidateInfo candidate)
        || candidate.isAccessible()
        || !GlassBoxErrorFilter.isTestCode(call.getContainingFile())
        || !opened(call, candidate.getElement())) {
      return;
    }
    if (!candidate.isApplicable()) {
      reportWrongArguments(arguments, candidate, holder);
    } else if (call instanceof PsiMethodCallExpression) {
      List<PsiClassType> unhandled = ExceptionUtil.getOwnUnhandledExceptions(call);
      if (!unhandled.isEmpty()) {
        report(JavaErrorKinds.EXCEPTION_UNHANDLED.create(call, unhandled), holder);
      }
    }
  }

  /** A method reference has no arguments to check, only exceptions the target must declare. */
  private static void annotate(PsiMethodReferenceExpression reference, AnnotationHolder holder) {
    JavaResolveResult resolved = reference.advancedResolve(false);
    if (!(resolved instanceof MethodCandidateInfo info) || !info.isApplicable()) {
      annotateUnresolved(reference, holder);
      return;
    }
    if (!(resolved.getElement() instanceof PsiMethod method)
        || resolved.isAccessible()
        || !GlassBoxErrorFilter.isTestCode(reference.getContainingFile())
        || !opened(reference, method)) {
      return;
    }
    List<PsiClassType> unhandled = ExceptionUtil.getOwnUnhandledExceptions(reference);
    if (!unhandled.isEmpty()) {
      report(JavaErrorKinds.EXCEPTION_UNHANDLED.create(reference, unhandled), holder);
    }
  }

  /**
   * A reference IntelliJ cannot resolve because it dropped the inaccessible overloads: the opened
   * one that the build picks keeps the exceptions it declares, as for a resolved reference.
   */
  private static void annotateUnresolved(
      PsiMethodReferenceExpression reference, AnnotationHolder holder) {
    PsiMethod opened =
        GlassBoxErrorFilter.isTestCode(reference.getContainingFile())
            ? OpenedReferences.opened(reference)
            : null;
    List<PsiClassType> unhandled =
        opened == null ? List.of() : OpenedReferences.unhandled(reference, opened);
    if (!unhandled.isEmpty()) {
      report(JavaErrorKinds.EXCEPTION_UNHANDLED.create(reference, unhandled), holder);
    }
  }

  /**
   * Whether GlassBox hides the access error: it opens the method itself, or the class it is
   * selected from, as in {@code client.session().close()} with an opened {@code Session}.
   */
  private static boolean opened(PsiElement place, PsiMethod method) {
    PsiReferenceExpression selection =
        place instanceof PsiMethodCallExpression call
            ? call.getMethodExpression()
            : place instanceof PsiReferenceExpression reference ? reference : null;
    // The class never opens a member that is closed by itself: that keeps its access error.
    return OpenedMembers.allows(place, method)
        || selection != null
            && method.hasModifierProperty(PsiModifier.PUBLIC)
            && GlassBoxErrorFilter.opensQualifyingClass(selection);
  }

  /** As IntelliJ does: on each mismatched argument, or on the whole list for a wrong count. */
  private static void reportWrongArguments(
      PsiExpressionList arguments, MethodCandidateInfo candidate, AnnotationHolder holder) {
    JavaMismatchedCallContext context = JavaMismatchedCallContext.create(arguments, candidate);
    List<PsiExpression> mismatched = context.mismatchedExpressions();
    if (mismatched.isEmpty() || context.argCountMismatch()) {
      report(JavaErrorKinds.CALL_WRONG_ARGUMENTS.create(arguments, context), holder);
      return;
    }
    for (PsiExpression argument : mismatched) {
      report(JavaErrorKinds.CALL_WRONG_ARGUMENTS.create(argument, context), holder);
    }
  }

  private static void report(JavaCompilationError<?, ?> error, AnnotationHolder holder) {
    holder
        .newAnnotation(HighlightSeverity.ERROR, error.description())
        .range(error.range())
        .create();
  }
}
