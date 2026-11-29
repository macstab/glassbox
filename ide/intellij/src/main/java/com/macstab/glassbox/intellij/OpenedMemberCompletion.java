/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.codeInsight.completion.util.ParenthesesInsertHandler;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.PsiResolveHelper;
import com.intellij.psi.util.PsiUtil;
import com.intellij.util.ProcessingContext;

/**
 * Offers the members GlassBox opens for the test class after {@code value.}: Java completion
 * leaves out members it considers inaccessible, which are exactly the opened ones.
 */
public final class OpenedMemberCompletion extends CompletionContributor {

  /** Creates the contributor; the platform instantiates it. */
  public OpenedMemberCompletion() {
    extend(
        CompletionType.BASIC,
        PlatformPatterns.psiElement().withParent(PsiReferenceExpression.class),
        new CompletionProvider<>() {
          @Override
          protected void addCompletions(
              CompletionParameters parameters, ProcessingContext context, CompletionResultSet result) {
            PsiElement position = parameters.getPosition();
            if (!GlassBoxErrorFilter.isTestCode(parameters.getOriginalFile())
                || !(position.getParent() instanceof PsiReferenceExpression reference)) {
              return;
            }
            PsiExpression qualifier = reference.getQualifierExpression();
            PsiClass type = qualifier == null ? null : PsiUtil.resolveClassInType(qualifier.getType());
            boolean statics = false;
            if (type == null && qualifier instanceof PsiReferenceExpression ref
                && ref.resolve() instanceof PsiClass named) {
              type = named;
              statics = true;
            }
            if (type == null) {
              return;
            }
            PsiResolveHelper helper = JavaPsiFacade.getInstance(position.getProject()).getResolveHelper();
            for (PsiField field : type.getAllFields()) {
              if (offer(field, statics, helper, position)) {
                result.addElement(
                    LookupElementBuilder.create(field, field.getName())
                        .withIcon(field.getIcon(0))
                        .withTypeText(field.getType().getPresentableText())
                        .withTailText("  (GlassBox)", true));
              }
            }
            for (PsiMethod method : type.getAllMethods()) {
              if (!method.isConstructor() && offer(method, statics, helper, position)) {
                result.addElement(
                    LookupElementBuilder.create(method, method.getName())
                        .withIcon(method.getIcon(0))
                        .withTailText(method.getParameterList().getText() + "  (GlassBox)", true)
                        .withTypeText(
                            method.getReturnType() == null ? "" : method.getReturnType().getPresentableText())
                        .withInsertHandler(
                            method.getParameterList().isEmpty()
                                ? ParenthesesInsertHandler.NO_PARAMETERS
                                : ParenthesesInsertHandler.WITH_PARAMETERS));
              }
            }
          }
        });
  }

  private static boolean offer(PsiMember member, boolean statics, PsiResolveHelper helper, PsiElement place) {
    if (statics && !member.hasModifierProperty(com.intellij.psi.PsiModifier.STATIC)) {
      return false;
    }
    return !helper.isAccessible(member, place, null) && OpenedMembers.allows(place, member);
  }
}
