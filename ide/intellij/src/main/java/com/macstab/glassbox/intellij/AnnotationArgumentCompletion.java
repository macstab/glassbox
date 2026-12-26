/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.List;

import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionProvider;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationParameterList;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.PsiReferenceExpression;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.ProcessingContext;
import com.macstab.glassbox.rules.OpeningSuggestions;

/**
 * Inside the arguments of GlassBox's own annotations: the conflicts for {@code accept} (also as a
 * whole attribute), the risks of {@code @GlassBoxAudit} and the versions for {@code until}. Java's
 * completion offers a string for {@code until} and no ranking for the constants; the versions come
 * from the project version in the build's policy.
 */
public final class AnnotationArgumentCompletion extends CompletionContributor {

  private static final String GLASSBOX_AUDIT = "com.macstab.glassbox.GlassBoxAudit";
  private static final String CONFLICT = "com.macstab.glassbox.api.Conflict";

  /** Creates the contributor; the platform instantiates it. */
  public AnnotationArgumentCompletion() {
    extend(
        CompletionType.BASIC,
        PlatformPatterns.psiElement().inside(PsiAnnotationParameterList.class),
        new CompletionProvider<>() {
          @Override
          protected void addCompletions(
              CompletionParameters parameters,
              ProcessingContext context,
              CompletionResultSet result) {
            complete(parameters, result);
          }
        });
  }

  private static void complete(CompletionParameters parameters, CompletionResultSet result) {
    PsiElement position = parameters.getPosition();
    // Inside a parameter list (the pattern above), so inside its annotation.
    PsiAnnotation annotation = PsiTreeUtil.getParentOfType(position, PsiAnnotation.class);
    String name = annotation.getQualifiedName();
    if (!(Openers.GLASSBOX.equals(name)
        || Openers.GLASSBOX_FOR.equals(name)
        || GLASSBOX_AUDIT.equals(name))) {
      return;
    }
    PsiNameValuePair pair = PsiTreeUtil.getParentOfType(position, PsiNameValuePair.class);
    PsiElement value = pair == null ? null : pair.getValue();
    boolean inValue = value != null && PsiTreeUtil.isAncestor(value, position, false);
    String attribute = pair == null ? null : pair.getName() == null ? "value" : pair.getName();
    if (inValue && position.getParent() instanceof PsiLiteralExpression literal) {
      if (name.equals(Openers.GLASSBOX) && "until".equals(attribute)) {
        versions(parameters, result, annotation, literal);
      }
      return;
    }
    if (inValue && position.getParent() instanceof PsiReferenceExpression reference) {
      if (reference.getQualifierExpression() == null) {
        values(result, name, attribute);
        if (pair.getName() == null) {
          // A word where an attribute may start: the same place as a name, not yet one.
          attributes(result, annotation, name);
        }
      }
    } else if (!inValue) {
      attributes(result, annotation, name);
    }
  }

  /** The conflicts to accept as a whole attribute, where none is declared. */
  private static void attributes(
      CompletionResultSet result, PsiAnnotation annotation, String name) {
    if (declares(annotation, "accept") || name.equals(GLASSBOX_AUDIT)) {
      return;
    }
    String owner = name.equals(Openers.GLASSBOX) ? Openers.GLASSBOX : CONFLICT;
    for (String conflict : List.of("OVERRIDE", "FRAMEWORK")) {
      result.addElement(
          insertion(
              "accept = " + owner + "." + conflict, "accept = " + simple(owner) + "." + conflict));
    }
  }

  private static void versions(
      CompletionParameters parameters,
      CompletionResultSet result,
      PsiAnnotation annotation,
      PsiLiteralExpression literal) {
    // What is typed between the quote and the caret: the default prefix stops at the first dot.
    int from = literal.getTextRange().getStartOffset() + 1;
    String typed =
        parameters.getEditor().getDocument().getText().substring(from, parameters.getOffset());
    CompletionResultSet versions = result.withPrefixMatcher(typed);
    for (String version :
        OpeningSuggestions.untilVersions(OpenedMembers.policy(annotation).projectVersion())) {
      versions.addElement(LookupElementBuilder.create(version));
    }
  }

  /** The constants after {@code accept =} and {@code risk =}, qualified, imported on insert. */
  private static void values(CompletionResultSet result, String annotation, String attribute) {
    List<String> constants = new ArrayList<>();
    if ("accept".equals(attribute) && !annotation.equals(GLASSBOX_AUDIT)) {
      String owner = annotation.equals(Openers.GLASSBOX) ? Openers.GLASSBOX : CONFLICT;
      constants.add(owner + ".OVERRIDE");
      constants.add(owner + ".FRAMEWORK");
    } else if ("risk".equals(attribute) && annotation.equals(GLASSBOX_AUDIT)) {
      for (String risk : OpeningSuggestions.RISKS) {
        constants.add(GLASSBOX_AUDIT + "." + risk);
      }
    }
    for (String constant : constants) {
      result.addElement(
          insertion(
              constant,
              simple(constant.substring(0, constant.lastIndexOf('.')))
                  + constant.substring(constant.lastIndexOf('.'))));
    }
  }

  /** A suggestion that inserts the qualified text and shortens it, which adds the import. */
  private static com.intellij.codeInsight.lookup.LookupElement insertion(
      String qualified, String presentable) {
    String constant = qualified.substring(qualified.lastIndexOf('.') + 1);
    return LookupElementBuilder.create(qualified)
        .withPresentableText(presentable)
        .withLookupString(presentable)
        .withLookupString(constant.toLowerCase(java.util.Locale.ROOT))
        .withLookupString(constant)
        .withTypeText("GlassBox")
        .withInsertHandler((context, item) -> {
          PsiDocumentManager.getInstance(context.getProject())
              .commitDocument(context.getDocument());
          // Offered inside an annotation only, so inserted into it.
          PsiAnnotation annotation =
              PsiTreeUtil.getParentOfType(
                  context.getFile().findElementAt(context.getStartOffset()), PsiAnnotation.class);
          JavaCodeStyleManager.getInstance(context.getProject()).shortenClassReferences(annotation);
        });
  }

  private static String simple(String qualified) {
    return qualified.substring(qualified.lastIndexOf('.') + 1);
  }

  private static boolean declares(PsiAnnotation annotation, String attribute) {
    return annotation.findDeclaredAttributeValue(attribute) != null;
  }
}
