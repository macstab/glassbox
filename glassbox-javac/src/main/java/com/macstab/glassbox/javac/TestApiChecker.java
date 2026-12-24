/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import javax.lang.model.element.Element;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic.Kind;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.TestApi;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

/**
 * GB0212: main code must not use the test API ({@code com.macstab.glassbox.api},
 * {@code @GlassBoxFor}). It is test-only: in main code it would ship with the product and open
 * nothing. {@code allowMain} downgrades the finding to a warning, for projects that opted out.
 */
final class TestApiChecker {

  private final Trees trees;
  private final Policy policy;
  private final boolean allowMain;
  private final Set<Tree> checked = Collections.newSetFromMap(new IdentityHashMap<>());

  TestApiChecker(JavacTask task, Policy policy, boolean allowMain) {
    this.trees = Trees.instance(task);
    this.policy = policy;
    this.allowMain = allowMain;
  }

  void check(CompilationUnitTree unit, TypeElement type) {
    TreePath path = trees.getPath(type);
    if (path == null || path.getCompilationUnit() != unit) {
      return;
    }
    new TreePathScanner<Void, Void>() {
      @Override
      public Void visitImport(ImportTree tree, Void unused) {
        return null;
      }

      @Override
      public Void visitIdentifier(IdentifierTree tree, Void unused) {
        report(tree);
        return super.visitIdentifier(tree, unused);
      }

      @Override
      public Void visitMemberSelect(MemberSelectTree tree, Void unused) {
        if (!report(tree)) {
          return super.visitMemberSelect(tree, unused);
        }
        return null;
      }

      private boolean report(Tree tree) {
        TypeElement used = usedType(trees.getElement(getCurrentPath()));
        if (used == null || !checked.add(tree)) {
          return false;
        }
        String qualifiedName = used.getQualifiedName().toString();
        if (!TestApi.isTestApi(qualifiedName)) {
          return false;
        }
        Diagnostics diagnostics = new Diagnostics(policy);
        diagnostics.report(RuleId.GB0212, qualifiedName, TestApi.message());
        for (Diagnostic diagnostic : diagnostics.all()) {
          trees.printMessage(
              diagnostic.severity() == Severity.ERROR && allowMain
                  ? Kind.WARNING
                  : DiagnosticReporter.kind(diagnostic),
              diagnostic.format(),
              tree,
              unit);
        }
        return true;
      }
    }.scan(path, null);
  }

  /**
   * The type a name uses: the type it names, or the type that declares the static member it names,
   * which a static import such as {@code PUBLIC} names without its type. Other members are reached
   * through a name of their type, and an annotation names its attributes, {@code reason = "..."}.
   */
  private static @Nullable TypeElement usedType(@Nullable Element element) {
    if (element instanceof TypeElement type) {
      return type;
    }
    return element != null && element.getModifiers().contains(Modifier.STATIC)
        ? (TypeElement) element.getEnclosingElement()
        : null;
  }
}
