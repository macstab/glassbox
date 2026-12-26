/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.Signature;
import org.eclipse.jdt.core.search.SearchMatch;
import org.eclipse.search.ui.ISearchQuery;
import org.eclipse.search.ui.ISearchResult;

import com.macstab.glassbox.jdt.fixes.TestUses;

/**
 * The search a click on the line "N uses in tests" runs: its result is exactly the matches {@link
 * TestUses#of} counts for that line, shown in the Search view like JDT's own reference searches.
 */
final class UsesSearchQuery implements ISearchQuery {

  /** Finds the uses of an element in test code. */
  @FunctionalInterface
  interface Finder {
    List<SearchMatch> find(IJavaElement element, IProgressMonitor monitor) throws CoreException;
  }

  private final IJavaElement element;
  private final Finder finder;
  private final UsesSearchResult result = new UsesSearchResult(this);
  private volatile boolean canceled;

  /**
   * Creates the query.
   *
   * @param element the opened member or type
   */
  UsesSearchQuery(IJavaElement element) {
    this(element, TestUses::of);
  }

  /**
   * Creates the query with its own way to find the uses.
   *
   * @param element the opened member or type
   * @param finder finds the uses of the element
   */
  UsesSearchQuery(IJavaElement element, Finder finder) {
    this.element = element;
    this.finder = finder;
  }

  @Override
  public IStatus run(IProgressMonitor monitor) {
    result.removeAll();
    canceled = false;
    try {
      for (SearchMatch use : finder.find(element, monitor)) {
        result.addMatch(matchOf(use));
      }
    } catch (CoreException e) {
      return e.getStatus();
    } catch (OperationCanceledException e) {
      canceled = true;
      return Status.CANCEL_STATUS;
    }
    return Status.OK_STATUS;
  }

  /** A match of {@link TestUses#of}: its element lies in a compilation unit. */
  private static UsesMatch matchOf(SearchMatch use) throws CoreException {
    String source =
        ((ICompilationUnit)
                ((IJavaElement) use.getElement()).getAncestor(IJavaElement.COMPILATION_UNIT))
            .getSource();
    source = source == null ? "" : source;
    int offset = use.getOffset();
    int start = source.lastIndexOf('\n', offset - 1) + 1;
    int end = source.indexOf('\n', offset);
    int line = 1 + (int) source.substring(0, start).chars().filter(c -> c == '\n').count();
    return new UsesMatch(
        (IFile) use.getResource(),
        offset,
        use.getLength(),
        line,
        source.substring(start, end < 0 ? source.length() : end).strip());
  }

  @Override
  public String getLabel() {
    int uses = result.getMatchCount();
    return "'"
        + nameOf(element)
        + "' - "
        + (uses == 1 ? "1 use" : uses + " uses")
        + " in tests"
        + (canceled ? " (canceled)" : "");
  }

  /** The element as a developer writes it: {@code Calc.state}, {@code Client.reset(String)}. */
  static String nameOf(IJavaElement element) {
    String name = element.getElementName();
    if (element instanceof IMethod method) {
      name += parameters(method);
    }
    return element.getParent() instanceof IType type ? type.getElementName() + "." + name : name;
  }

  private static String parameters(IMethod method) {
    return Arrays.stream(method.getParameterTypes())
        .map(type -> Signature.getSimpleName(Signature.toString(type)))
        .collect(Collectors.joining(", ", "(", ")"));
  }

  @Override
  public boolean canRerun() {
    return true;
  }

  @Override
  public boolean canRunInBackground() {
    return true;
  }

  @Override
  public ISearchResult getSearchResult() {
    return result;
  }
}
