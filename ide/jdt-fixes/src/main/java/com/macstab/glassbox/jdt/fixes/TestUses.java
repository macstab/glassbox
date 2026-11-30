/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.List;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.search.IJavaSearchConstants;
import org.eclipse.jdt.core.search.SearchEngine;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.jdt.core.search.SearchParticipant;
import org.eclipse.jdt.core.search.SearchPattern;
import org.eclipse.jdt.core.search.SearchRequestor;
import org.jspecify.annotations.Nullable;

/**
 * The uses in test code of a member {@code @GlassBox} opens, for the line above it ("N uses in
 * tests") in Eclipse and VS Code.
 */
public final class TestUses {

  private TestUses() {}

  /**
   * The element declared at an offset of a compilation unit, the one a {@link
   * DeclarationChecks.Opened} mark names.
   *
   * @return the element, or {@code null} if there is none
   */
  public static @Nullable IJavaElement at(ICompilationUnit unit, int offset) throws CoreException {
    IJavaElement[] elements = unit.codeSelect(offset, 0);
    return elements.length == 0 ? null : elements[0];
  }

  /**
   * Every reference to an element the search engine finds in test sources of its project, also the
   * ones it calls potential (it may not see the opening).
   */
  public static List<SearchMatch> of(IJavaElement element, @Nullable IProgressMonitor monitor)
      throws CoreException {
    List<SearchMatch> result = new ArrayList<>();
    new SearchEngine()
        .search(
            SearchPattern.createPattern(element, IJavaSearchConstants.REFERENCES),
            new SearchParticipant[] {SearchEngine.getDefaultSearchParticipant()},
            SearchEngine.createJavaSearchScope(new IJavaElement[] {element.getJavaProject()}),
            new SearchRequestor() {
              @Override
              public void acceptSearchMatch(SearchMatch match) {
                if (match.getResource() != null
                    && match.getElement() instanceof IJavaElement user
                    && user.getAncestor(IJavaElement.COMPILATION_UNIT)
                        instanceof ICompilationUnit cu
                    && JavaModelProject.isTest(cu)) {
                  result.add(match);
                }
              }
            },
            monitor);
    return result;
  }

  /** The line above an opened member: its message and how often tests use it. */
  public static String label(String message, int uses) {
    return message + " · " + (uses == 1 ? "1 use" : uses + " uses") + " in tests";
  }
}
