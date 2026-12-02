/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import org.jetbrains.annotations.Nullable;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMember;
import com.intellij.psi.search.GlobalSearchScopesCore;
import com.intellij.psi.search.SearchScope;
import com.intellij.psi.search.UseScopeEnlarger;

/**
 * Tests use the members {@code @GlassBox} opens: IntelliJ limits the use scope of a private member
 * to its file and of a package-private one to its package, so Find Usages, the gutter icon and
 * rename would miss the tests. Their use scope also covers the project's test sources.
 */
public final class OpenedUseScope extends UseScopeEnlarger {

  /** Creates the enlarger; the platform instantiates it. */
  public OpenedUseScope() {}

  @Override
  public @Nullable SearchScope getAdditionalUseScope(PsiElement element) {
    return element instanceof PsiMember member && OpenedMembers.openedByGlassBox(member)
        ? GlobalSearchScopesCore.projectTestScope(element.getProject())
        : null;
  }
}
