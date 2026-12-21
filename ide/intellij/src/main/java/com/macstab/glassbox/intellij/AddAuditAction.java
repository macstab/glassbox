/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import org.jetbrains.annotations.Nullable;

import com.intellij.codeInsight.template.impl.ConstantNode;
import com.intellij.modcommand.ActionContext;
import com.intellij.modcommand.ModPsiUpdater;
import com.intellij.modcommand.ModTemplateBuilder;
import com.intellij.modcommand.Presentation;
import com.intellij.modcommand.PsiUpdateModCommandAction;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.macstab.glassbox.rules.OpeningSuggestions;

/**
 * The optional {@code @GlassBoxAudit} on an element that {@code @GlassBox} opens: the risk LOW, as
 * the build's GB0108 suggests, with the other risks as the choices of its template, and an empty
 * ticket to fill. Offered in the element's header, never applied on its own.
 */
public final class AddAuditAction extends PsiUpdateModCommandAction<PsiMember> {

  private static final String GLASSBOX_AUDIT = "com.macstab.glassbox.GlassBoxAudit";

  /** Creates the intention; the platform instantiates it. */
  public AddAuditAction() {
    super(PsiMember.class);
  }

  /** Creates the quick fix of GB0108 for {@code member}. */
  AddAuditAction(PsiMember member) {
    super(member);
  }

  @Override
  public String getFamilyName() {
    return "Add @GlassBoxAudit";
  }

  @Override
  protected @Nullable Presentation getPresentation(ActionContext context, PsiMember member) {
    PsiModifierList modifiers = member.getModifierList();
    if (modifiers == null
        || !modifiers.hasAnnotation(Openers.GLASSBOX)
        || modifiers.hasAnnotation(GLASSBOX_AUDIT)
        || GlassBoxErrorFilter.isTestCode(member.getContainingFile())
        || context.offset() > headerEnd(member)) {
      return null;
    }
    return Presentation.of(getFamilyName());
  }

  private static int headerEnd(PsiMember member) {
    if (member instanceof PsiMethod method && method.getBody() != null) {
      return method.getBody().getTextRange().getStartOffset();
    }
    if (member instanceof PsiClass type && type.getLBrace() != null) {
      return type.getLBrace().getTextRange().getStartOffset();
    }
    return member.getTextRange().getEndOffset();
  }

  @Override
  protected void invoke(ActionContext context, PsiMember member, ModPsiUpdater updater) {
    PsiModifierList modifiers = member.getModifierList();
    if (modifiers == null) {
      // Not reached today: a member always has a modifier list; kept so a PSI change makes the fix
      // do nothing instead of throwing.
      return;
    }
    PsiAnnotation created =
        JavaPsiFacade.getElementFactory(member.getProject())
            .createAnnotationFromText(OpeningSuggestions.audit(GLASSBOX_AUDIT), member);
    PsiAnnotation added = (PsiAnnotation) modifiers.addBefore(created, modifiers.getFirstChild());
    JavaCodeStyleManager.getInstance(member.getProject()).shortenClassReferences(added);
    ModTemplateBuilder template = updater.templateBuilder();
    PsiAnnotationMemberValue risk = added.findDeclaredAttributeValue("risk");
    PsiAnnotationMemberValue ticket = added.findDeclaredAttributeValue("ticket");
    // Not reached today: OpeningSuggestions.audit always writes both attributes; the checks keep a
    // change of that text from making the fix throw.
    if (risk != null) {
      List<String> choices =
          OpeningSuggestions.RISKS.stream().map(name -> "GlassBoxAudit." + name).toList();
      template.field(
          risk, "risk", new ConstantNode("GlassBoxAudit.LOW").withLookupStrings(choices));
    }
    if (ticket != null) {
      template.field(ticket, new TextRange(1, 1), "ticket", new ConstantNode(""));
    }
  }
}
