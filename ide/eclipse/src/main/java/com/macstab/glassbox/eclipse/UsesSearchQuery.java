/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Consumer;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.OperationCanceledException;
import org.eclipse.core.runtime.Status;
import org.eclipse.jdt.core.Flags;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IMethod;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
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
  private final Consumer<UsesSearchResult> watch;
  private final UsesSearchResult result = new UsesSearchResult(this);
  private volatile boolean canceled;
  private boolean watched;

  /**
   * Creates the query.
   *
   * @param element the opened member or type
   */
  UsesSearchQuery(IJavaElement element) {
    this(element, TestUses::of, UsesSearchUpdater::watch);
  }

  /**
   * Creates the query with its own way to find the uses.
   *
   * @param element the opened member or type
   * @param finder finds the uses of the element
   */
  UsesSearchQuery(IJavaElement element, Finder finder) {
    this(element, finder, result -> {});
  }

  /**
   * Creates the query with its own way to find the uses and to keep them up to date.
   *
   * @param element the opened member or type
   * @param finder finds the uses of the element
   * @param watch starts keeping the result up to date, when the query runs for the first time
   */
  UsesSearchQuery(IJavaElement element, Finder finder, Consumer<UsesSearchResult> watch) {
    this.element = element;
    this.finder = finder;
    this.watch = watch;
  }

  @Override
  public IStatus run(IProgressMonitor monitor) {
    if (!watched) {
      watched = true;
      watch.accept(result);
    }
    result.removeAll();
    canceled = false;
    Map<ICompilationUnit, SourceLines> lines = new HashMap<>();
    try {
      for (SearchMatch use : finder.find(element, monitor)) {
        result.addMatch(matchOf(use, lines));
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
  private static UsesMatch matchOf(SearchMatch use, Map<ICompilationUnit, SourceLines> lines)
      throws CoreException {
    ICompilationUnit unit =
        (ICompilationUnit)
            ((IJavaElement) use.getElement()).getAncestor(IJavaElement.COMPILATION_UNIT);
    SourceLines source = lines.get(unit);
    if (source == null) {
      String text = unit.getSource();
      source = new SourceLines(text == null ? "" : text);
      lines.put(unit, source);
    }
    int line = source.lineAt(use.getOffset());
    return new UsesMatch(
        (IFile) use.getResource(), use.getOffset(), use.getLength(), line, source.text(line));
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

  /**
   * The element as a developer writes it: {@code Calc.state}, {@code Client.reset(String)}, and a
   * constructor as JDT labels it, {@code Calc(int)}.
   */
  static String nameOf(IJavaElement element) {
    String name = element.getElementName();
    boolean constructor = false;
    if (element instanceof IMethod method) {
      name += parameters(method);
      constructor = isConstructor(method);
    }
    return !constructor && element.getParent() instanceof IType type
        ? type.getElementName() + "." + name
        : name;
  }

  private static String parameters(IMethod method) {
    String[] types = method.getParameterTypes();
    boolean varargs = isVarargs(method);
    StringJoiner list = new StringJoiner(", ", "(", ")");
    for (int i = 0; i < types.length; i++) {
      String name = Signature.getSimpleName(Signature.toString(types[i]));
      list.add(
          varargs && i == types.length - 1 ? name.substring(0, name.length() - 2) + "..." : name);
    }
    return list.toString();
  }

  // A method the model cannot read is labelled as a plain method rather than failing the label.
  private static boolean isConstructor(IMethod method) {
    try {
      return method.isConstructor();
    } catch (JavaModelException e) {
      return false;
    }
  }

  private static boolean isVarargs(IMethod method) {
    try {
      return Flags.isVarargs(method.getFlags());
    } catch (JavaModelException e) {
      return false;
    }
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
