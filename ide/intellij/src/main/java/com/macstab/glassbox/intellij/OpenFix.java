/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import org.jetbrains.annotations.Nullable;

import com.intellij.modcommand.ActionContext;
import com.intellij.modcommand.ModPsiUpdater;
import com.intellij.modcommand.Presentation;
import com.intellij.modcommand.PsiUpdateModCommandAction;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMember;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;

/**
 * Opens the element a test cannot access: {@code @GlassBox} on an element of the main code, or
 * {@code @GlassBoxFor} in the test class for a library class.
 */
final class OpenFix extends PsiUpdateModCommandAction<PsiElement> {

  private final SmartPsiElementPointer<PsiMember> target;
  private final Openers.Way way;
  private final String text;

  OpenFix(PsiElement place, PsiMember target, Openers.Way way) {
    super(place);
    this.target = SmartPointerManager.createPointer(target);
    this.way = way;
    String name = describe(target);
    this.text =
        way == Openers.Way.GLASSBOX
            ? "Open " + name + " for tests with @GlassBox"
            : "Open " + name + " for this test class with @GlassBoxFor";
  }

  @Override
  public String getFamilyName() {
    return "GlassBox: open for tests";
  }

  @Override
  protected @Nullable Presentation getPresentation(ActionContext context, PsiElement place) {
    return target.getElement() == null ? null : Presentation.of(text);
  }

  @Override
  protected void invoke(ActionContext context, PsiElement place, ModPsiUpdater updater) {
    PsiMember member = target.getElement();
    if (member == null) {
      return;
    }
    if (way == Openers.Way.GLASSBOX) {
      Openers.openWithGlassBox(updater.getWritable(member));
    } else {
      Openers.openWithGlassBoxFor(member, place);
    }
  }

  static String describe(PsiMember member) {
    PsiClass owner = member instanceof PsiClass type ? type : member.getContainingClass();
    String ownerName = owner == null || owner.getName() == null ? "" : owner.getName();
    if (member instanceof PsiClass) {
      return "'" + ownerName + "'";
    }
    String suffix = member instanceof com.intellij.psi.PsiMethod ? "()" : "";
    return "'" + ownerName + "." + member.getName() + suffix + "'";
  }
}
