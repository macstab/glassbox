/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.Optional;
import java.util.function.Consumer;

import com.intellij.codeInsight.daemon.impl.analysis.JavaErrorFixProvider;
import com.intellij.codeInsight.intention.CommonIntentionAction;
import com.intellij.java.codeserver.highlighting.errors.JavaCompilationError;
import com.intellij.java.codeserver.highlighting.errors.JavaErrorKinds;
import com.intellij.psi.JavaResolveResult;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMember;

/**
 * Offers to open what a test cannot access, on the access error itself: the fix the developer
 * needs, where the error shows.
 */
public final class GlassBoxFixProvider implements JavaErrorFixProvider {

  /** Creates the provider; the platform instantiates it. */
  public GlassBoxFixProvider() {}

  @Override
  @SuppressWarnings("unchecked")
  public void registerFixes(
      JavaCompilationError<?, ?> error, Consumer<? super CommonIntentionAction> sink) {
    PsiElement place = error.psi();
    if (!GlassBoxErrorFilter.isTestCode(place.getContainingFile())
        || !GlassBoxModules.uses(place)) {
      return;
    }
    Optional<JavaCompilationError<PsiElement, JavaResolveResult>> access =
        error.forKind(
            JavaErrorKinds.ACCESS_PRIVATE,
            JavaErrorKinds.ACCESS_PROTECTED,
            JavaErrorKinds.ACCESS_PACKAGE_LOCAL);
    PsiMember target = null;
    if (access.isPresent() && access.get().context().getElement() instanceof PsiMember member) {
      target = member;
    } else {
      Optional<JavaCompilationError<PsiElement, PsiClass>> type =
          error.forKind(JavaErrorKinds.CLASS_NOT_ACCESSIBLE, JavaErrorKinds.TYPE_INACCESSIBLE);
      if (type.isPresent()) {
        target = type.get().context();
      }
    }
    if (target == null) {
      return;
    }
    Openers.Way way = Openers.way(target, place);
    if (way == Openers.Way.GLASSBOX && target.hasAnnotation(Openers.GLASSBOX)) {
      // Opened already; the access rules of the declaration forbid this test class.
      return;
    }
    if (way != Openers.Way.NONE) {
      sink.accept(new OpenFix(place, target, way));
    }
    if (way == Openers.Way.GLASSBOX && Openers.testClassName(place) != null) {
      // The narrower alternative: only the test class that needs it.
      sink.accept(new OpenFix(place, target, way, true));
    }
  }
}
