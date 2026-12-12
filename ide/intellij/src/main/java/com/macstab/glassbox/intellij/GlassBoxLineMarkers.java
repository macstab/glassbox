/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import javax.swing.Icon;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder;
import com.intellij.openapi.util.IconLoader;
import com.intellij.openapi.util.NotNullLazyValue;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnnotationMemberValue;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiMember;
import com.intellij.psi.search.GlobalSearchScopesCore;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.Policy;

/**
 * A gutter icon on every element opened with {@code @GlassBox}: the reason, and navigation to the
 * tests that use it.
 */
public final class GlassBoxLineMarkers extends RelatedItemLineMarkerProvider {

  /** A glass cube with its core visible; not the run triangle, which it was easy to take for. */
  static final Icon OPENED = IconLoader.getIcon("/icons/opened.svg", GlassBoxLineMarkers.class);

  /** Creates the provider; the platform instantiates it. */
  public GlassBoxLineMarkers() {}

  /** The entry in Settings, Editor, General, Gutter Icons. */
  @Override
  public String getName() {
    return "GlassBox: opened for tests";
  }

  @Override
  public Icon getIcon() {
    return OPENED;
  }

  @Override
  protected void collectNavigationMarkers(
      PsiElement element, Collection<? super RelatedItemLineMarkerInfo<?>> result) {
    if (!(element instanceof PsiIdentifier identifier)
        || !(identifier.getParent() instanceof PsiMember member)
        || member.getModifierList() == null) {
      return;
    }
    PsiAnnotation annotation = member.getModifierList().findAnnotation(Openers.GLASSBOX);
    if (annotation == null || !opens(member, annotation)) {
      return;
    }
    PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue("value");
    String reason =
        value instanceof PsiLiteralExpression literal
                && literal.getValue() instanceof String text
                && !text.isBlank()
            ? ": " + text
            : "";
    NotNullLazyValue<Collection<? extends PsiElement>> usages =
        NotNullLazyValue.lazy(() -> {
          List<PsiElement> found = new ArrayList<>();
          ReferencesSearch.search(
                  member, GlobalSearchScopesCore.projectTestScope(member.getProject()))
              .forEach(reference -> {
                found.add(reference.getElement());
                return true;
              });
          return found;
        });
    result.add(
        NavigationGutterIconBuilder.create(OPENED)
            .setTargets(usages)
            .setTooltipText("Opened for tests by @GlassBox" + reason)
            .setPopupTitle("Tests Using " + OpenFix.describe(member))
            .setEmptyPopupText("No test uses it yet")
            .createLineMarkerInfo(identifier));
  }

  /**
   * Whether the build opens the element: main code, and a declaration that is valid. An invalid one
   * gets its problem from the inspection, not a mark that says it is opened.
   */
  private static boolean opens(PsiMember member, PsiAnnotation annotation) {
    if (GlassBoxErrorFilter.isTestCode(member.getContainingFile())) {
      return false;
    }
    ElementInfo element = OpenedMembers.describe(member);
    Map<String, Object> values = OpenedMembers.values(annotation);
    return element != null
        && values != null
        && DeclarationValidator.validate(
            element,
            GlassBoxSpec.parse(values, element, new Diagnostics(Policy.defaults())),
            new Diagnostics(Policy.defaults()));
  }
}
