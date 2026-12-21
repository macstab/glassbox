/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import org.jetbrains.annotations.Nullable;

import com.intellij.codeInsight.template.impl.ConstantNode;
import com.intellij.modcommand.ActionContext;
import com.intellij.modcommand.ModPsiUpdater;
import com.intellij.modcommand.ModTemplateBuilder;
import com.intellij.modcommand.Presentation;
import com.intellij.modcommand.PsiUpdateModCommandAction;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.macstab.glassbox.rules.OpeningSuggestions;

/**
 * Opens the element a test cannot access: {@code @GlassBox} on an element of the main code, or
 * {@code @GlassBoxFor} in the test class for a library class.
 */
final class OpenFix extends PsiUpdateModCommandAction<PsiElement> {

  private final SmartPsiElementPointer<PsiMember> target;
  private final Openers.Way way;
  private final boolean onlyThisTestClass;
  private final String text;

  OpenFix(PsiElement place, PsiMember target, Openers.Way way) {
    this(place, target, way, false);
  }

  /**
   * @param onlyThisTestClass for {@code @GlassBox}: restricts the access to the test class at
   *     {@code place} ({@code testClasses})
   */
  OpenFix(PsiElement place, PsiMember target, Openers.Way way, boolean onlyThisTestClass) {
    super(place);
    this.target = SmartPointerManager.createPointer(target);
    this.way = way;
    this.onlyThisTestClass = onlyThisTestClass;
    String name = describe(target);
    String testClass = Openers.testClassName(place);
    this.text =
        way != Openers.Way.GLASSBOX
            ? OpeningSuggestions.openForThisTestClass(name)
            : onlyThisTestClass && testClass != null
                ? OpeningSuggestions.openOnlyForTest(name, testClass)
                : OpeningSuggestions.openForTests(name);
  }

  @Override
  public String getFamilyName() {
    return "GlassBox: open for tests";
  }

  @Override
  protected @Nullable Presentation getPresentation(ActionContext context, PsiElement place) {
    PsiMember member = target.getElement();
    if (member == null) {
      return null;
    }
    // Not offered where it would do nothing: an import (no test class to annotate) and a
    // declaration without selection (it opens every member already). The error stays.
    return way == Openers.Way.GLASSBOX_FOR && !Openers.canOpenWithGlassBoxFor(member, place)
        ? null
        : Presentation.of(text);
  }

  @Override
  protected void invoke(ActionContext context, PsiElement place, ModPsiUpdater updater) {
    PsiMember member = target.getElement();
    if (member == null) {
      return;
    }
    PsiAnnotation created =
        way == Openers.Way.GLASSBOX
            ? Openers.openWithGlassBox(
                member, updater.getWritable(member), place, onlyThisTestClass)
            : Openers.openWithGlassBoxFor(member, place);
    placeCaret(updater, created, place);
  }

  /**
   * Starts a template on the empty values of a new declaration (the reason, a required {@code
   * until}): the caret between the quotes of the first, Tab to the next.
   */
  static void placeCaret(
      ModPsiUpdater updater, @Nullable PsiAnnotation annotation, PsiElement place) {
    if (annotation == null) {
      return;
    }
    // The loops below rely on the text Openers writes: named attributes, the empty reason first. A
    // change of that text makes the caret stay where it is instead of throwing.
    if (annotation.getContainingFile() != place.getContainingFile()) {
      // A declaration in another file: templates work in the file the fix was invoked in only, so
      // the editor goes to the declaration with the caret between the quotes of the reason.
      for (PsiNameValuePair attribute : annotation.getParameterList().getAttributes()) {
        if (attribute.getValue() instanceof PsiLiteralExpression literal
            && "".equals(literal.getValue())) {
          updater.moveCaretTo(literal);
          updater.moveCaretTo(literal.getTextRange().getStartOffset() + 1);
          return;
        }
      }
      return;
    }
    ModTemplateBuilder template = updater.templateBuilder();
    for (PsiNameValuePair attribute : annotation.getParameterList().getAttributes()) {
      if (attribute.getValue() instanceof PsiLiteralExpression literal
          && "".equals(literal.getValue())) {
        String name = attribute.getName() == null ? "value" : attribute.getName();
        template.field(literal, new TextRange(1, 1), name, new ConstantNode(""));
      }
    }
  }

  static String describe(PsiMember member) {
    PsiClass owner = member instanceof PsiClass type ? type : member.getContainingClass();
    String ownerName = owner == null || owner.getName() == null ? "" : owner.getName();
    if (member instanceof PsiClass) {
      return "'" + ownerName + "'";
    }
    String suffix = member instanceof PsiMethod ? "()" : "";
    return "'" + ownerName + "." + member.getName() + suffix + "'";
  }
}
