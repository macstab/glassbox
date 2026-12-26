/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jetbrains.annotations.Nullable;

import com.intellij.modcommand.ActionContext;
import com.intellij.modcommand.ModPsiUpdater;
import com.intellij.modcommand.Presentation;
import com.intellij.modcommand.PsiUpdateModCommandAction;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiJavaCodeReferenceElement;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethodCallExpression;
import com.intellij.psi.PsiResolveHelper;
import com.intellij.psi.util.PsiTreeUtil;
import com.macstab.glassbox.rules.AccessKind;

/**
 * Replaces reflective access with plain Java and opens the target with {@code @GlassBox} or
 * {@code @GlassBoxFor} ({@link ReflectionRewriter}, {@link Openers}).
 */
public final class ReplaceReflectionAction
    extends PsiUpdateModCommandAction<PsiMethodCallExpression> {

  /** Creates the intention; the platform instantiates it. */
  public ReplaceReflectionAction() {
    super(PsiMethodCallExpression.class);
  }

  @Override
  public String getFamilyName() {
    return "GlassBox: replace reflection with direct access";
  }

  @Override
  protected @Nullable Presentation getPresentation(
      ActionContext context, PsiMethodCallExpression call) {
    if (!GlassBoxErrorFilter.isTestCode(call.getContainingFile()) || !GlassBoxModules.uses(call)) {
      return null;
    }
    ReflectionRewriter.Rewrite rewrite = offered(call);
    return rewrite == null
        ? null
        : Presentation.of(
            "Replace reflection with direct access to "
                + OpenFix.describe(rewrite.targets().get(0))
                + " (GlassBox)");
  }

  /**
   * The rewrite at the call, if the test can use what it opens: every target can be opened, and a
   * {@code @GlassBox} that already opens one allows this test class. Else the new code would not
   * compile.
   */
  static ReflectionRewriter.@Nullable Rewrite offered(PsiMethodCallExpression call) {
    ReflectionRewriter.Rewrite rewrite = ReflectionRewriter.find(call);
    return rewrite != null
            && rewrite.targets().stream()
                .allMatch(target -> opens(target, call, kindsOf(rewrite, target)))
        ? rewrite
        : null;
  }

  /** The access the new code makes to the member; to its classes it only refers. */
  private static @Nullable Set<AccessKind> kindsOf(
      ReflectionRewriter.Rewrite rewrite, PsiMember target) {
    return target == rewrite.targets().get(0) ? rewrite.kinds() : null;
  }

  private static boolean opens(
      PsiMember target, PsiElement place, @Nullable Set<AccessKind> kinds) {
    Openers.Way way = Openers.way(target, place);
    return way != Openers.Way.NONE
        && (way != Openers.Way.GLASSBOX
            || !OpenedMembers.openedByGlassBox(target)
            || OpenedMembers.allows(place, target, kinds));
  }

  @Override
  protected void invoke(
      ActionContext context, PsiMethodCallExpression call, ModPsiUpdater updater) {
    ReflectionRewriter.Rewrite rewrite = ReflectionRewriter.find(call);
    if (rewrite == null) {
      return;
    }
    // Elements of other files must be requested before this file changes.
    Map<PsiMember, Openers.Way> ways = new LinkedHashMap<>();
    Map<PsiMember, PsiMember> writable = new LinkedHashMap<>();
    PsiResolveHelper resolver = JavaPsiFacade.getInstance(call.getProject()).getResolveHelper();
    for (PsiMember target : rewrite.targets()) {
      Openers.Way way = Openers.way(target, call);
      ways.put(target, way);
      // A target the test can already use, such as a package-private class of its own package,
      // needs no @GlassBox.
      if (way == Openers.Way.GLASSBOX
          && !target.hasAnnotation(Openers.GLASSBOX)
          && !resolver.isAccessible(target, call, null)) {
        writable.put(target, updater.getWritable(target));
      }
    }
    List<PsiElement> code = rewrite.apply().get();
    for (PsiMember target : rewrite.targets()) {
      PsiElement place = placeOf(code, target);
      if (place == null) {
        continue;
      }
      switch (ways.get(target)) {
        case GLASSBOX -> {
          PsiMember copy = writable.get(target);
          if (copy != null) {
            Openers.openWithGlassBox(target, copy, null, false);
          }
        }
        case GLASSBOX_FOR -> {
          if (!OpenedMembers.allows(place, target)) {
            Openers.openWithGlassBoxFor(target, place);
          }
        }
        case NONE -> {}
      }
    }
    ReflectionRewriter.finish(code);
  }

  /** The reference to the target in the new code, where an access error would show. */
  private static @Nullable PsiElement placeOf(List<PsiElement> code, PsiMember target) {
    for (PsiElement element : code) {
      for (PsiJavaCodeReferenceElement reference :
          PsiTreeUtil.findChildrenOfAnyType(element, false, PsiJavaCodeReferenceElement.class)) {
        if (target.equals(reference.resolve())) {
          return reference;
        }
      }
    }
    return code.isEmpty() ? null : code.get(0);
  }
}
