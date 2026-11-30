/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import javax.lang.model.element.Element;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.Elements;
import javax.tools.Diagnostic.Kind;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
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

  private static final String API = "com.macstab.glassbox.api";

  private final Trees trees;
  private final Elements elements;
  private final Policy policy;
  private final boolean allowMain;
  private final Set<Tree> checked = Collections.newSetFromMap(new IdentityHashMap<>());

  TestApiChecker(JavacTask task, Policy policy, boolean allowMain) {
    this.trees = Trees.instance(task);
    this.elements = task.getElements();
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
        Element element = trees.getElement(getCurrentPath());
        if (!(element instanceof TypeElement used) || !checked.add(tree)) {
          return false;
        }
        PackageElement owner = elements.getPackageOf(used);
        if (owner == null || !owner.getQualifiedName().contentEquals(API)) {
          return false;
        }
        Diagnostics diagnostics = new Diagnostics(policy);
        diagnostics.report(
            RuleId.GB0212,
            used.getQualifiedName().toString(),
            "is GlassBox's test API; use it in test code only, main code ships with the product");
        for (Diagnostic diagnostic : diagnostics.all()) {
          trees.printMessage(
              diagnostic.severity() == com.macstab.glassbox.rules.Severity.ERROR && !allowMain
                  ? Kind.ERROR
                  : Kind.WARNING,
              diagnostic.format(),
              tree,
              unit);
        }
        return true;
      }
    }.scan(path, null);
  }
}
