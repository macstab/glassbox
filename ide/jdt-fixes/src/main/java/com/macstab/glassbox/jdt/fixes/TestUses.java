/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.ClassInstanceCreation;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Name;
import org.eclipse.jdt.core.dom.NodeFinder;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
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
   * @param unit the compilation unit
   * @param offset the offset of the declaration
   * @return the element, or {@code null} if there is none
   * @throws CoreException if the unit cannot be read
   */
  public static @Nullable IJavaElement at(ICompilationUnit unit, int offset) throws CoreException {
    IJavaElement[] elements = unit.codeSelect(offset, 0);
    return elements.length == 0 ? null : elements[0];
  }

  /**
   * Every reference to an element the search engine finds in test sources of its project, also the
   * ones it calls potential (it may not see the opening).
   *
   * @param element the opened member or type
   * @param monitor the progress monitor, or {@code null}
   * @return the matches in test sources
   * @throws CoreException if the search fails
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

  /**
   * The key of the member or type declared at an offset of a parsed unit, such as the start of a
   * {@link DeclarationChecks.Opened} mark; for counting its uses without a search engine ({@link
   * #count}), as NetBeans does.
   *
   * @param unit the unit, parsed with bindings
   * @param offset the offset of the declaration
   * @return the binding key, or {@code null} if nothing is declared there
   */
  public static @Nullable String keyAt(CompilationUnit unit, int offset) {
    for (ASTNode node = NodeFinder.perform(unit, offset, 0);
        node != null;
        node = node.getParent()) {
      IBinding binding =
          node instanceof VariableDeclarationFragment field
              ? field.resolveBinding()
              : node instanceof MethodDeclaration method
                  ? method.resolveBinding()
                  : node instanceof AbstractTypeDeclaration type ? type.resolveBinding() : null;
      if (binding != null) {
        return declarationKey(binding);
      }
    }
    return null;
  }

  /**
   * How often a parsed unit uses the declarations with these keys ({@link #keyAt}).
   *
   * @param unit the unit, parsed with bindings
   * @param keys the binding keys of the declarations
   * @return the number of uses per key, only keys that are used
   */
  public static Map<String, Integer> count(CompilationUnit unit, Set<String> keys) {
    return count(unit, keys::contains);
  }

  /**
   * How often a parsed unit uses each declaration, whichever: the answer for any set of keys, small
   * enough to keep instead of the unit ({@link #count}).
   *
   * @param unit the unit, parsed with bindings
   * @return the number of uses per binding key, only keys that are used
   */
  public static Map<String, Integer> countAll(CompilationUnit unit) {
    return count(unit, key -> true);
  }

  private static Map<String, Integer> count(CompilationUnit unit, Predicate<String> wanted) {
    Map<String, Integer> result = new HashMap<>();
    unit.accept(
        new ASTVisitor() {
          @Override
          public boolean visit(SimpleName node) {
            if (node.isDeclaration() || isInsideImport(node)) {
              return true;
            }
            IBinding binding = node.resolveBinding();
            // A constructor call names its type; the creation below counts the constructor.
            if (binding != null
                && !(binding instanceof ITypeBinding && namesAConstructorType(node))) {
              add(declarationKey(binding));
            }
            return true;
          }

          @Override
          public boolean visit(ClassInstanceCreation node) {
            IMethodBinding constructor = node.resolveConstructorBinding();
            if (constructor != null) {
              add(declarationKey(constructor));
            }
            return true;
          }

          private void add(@Nullable String key) {
            if (key != null && wanted.test(key)) {
              result.merge(key, 1, Integer::sum);
            }
          }
        });
    return result;
  }

  /** {@code true} inside an {@code import}: a name there is not a use, just the declaration. */
  private static boolean isInsideImport(ASTNode node) {
    for (ASTNode current = node; current != null; current = current.getParent()) {
      if (current instanceof ImportDeclaration) {
        return true;
      }
      if (!(current instanceof Name)) {
        return false;
      }
    }
    return false;
  }

  /**
   * {@code true} for the type name of {@code new a.b.Foo()} or {@code new Outer.Inner()}: a
   * qualified name nests the enclosing {@code Type} below one or more {@code QualifiedName}s, so
   * the constructor's {@code ClassInstanceCreation} is not the name's direct grandparent.
   */
  private static boolean namesAConstructorType(ASTNode node) {
    ASTNode current = node;
    while (current.getParent() instanceof Name) {
      current = current.getParent();
    }
    return current.getParent() instanceof Type
        && current.getParent().getParent() instanceof ClassInstanceCreation;
  }

  private static @Nullable String declarationKey(IBinding binding) {
    if (binding instanceof IVariableBinding variable) {
      return variable.isField() ? variable.getVariableDeclaration().getKey() : null;
    }
    if (binding instanceof IMethodBinding method) {
      return method.getMethodDeclaration().getKey();
    }
    if (binding instanceof ITypeBinding type) {
      return type.getTypeDeclaration().getKey();
    }
    return null;
  }

  /**
   * The line above an opened member: its message and how often tests use it.
   *
   * @param message the opened member's message
   * @param uses how often tests use it
   * @return the label, for example "… · 2 uses in tests"
   */
  public static String label(String message, int uses) {
    return message + " · " + (uses == 1 ? "1 use" : uses + " uses") + " in tests";
  }
}
