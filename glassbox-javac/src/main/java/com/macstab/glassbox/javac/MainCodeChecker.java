/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic.Kind;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.GlassBoxAuditSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.ModifiersTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

/**
 * Validates every {@code @GlassBox} declaration of a compiled class and reports findings at the
 * annotation.
 */
final class MainCodeChecker {

  private final Trees trees;
  private final ModelElements model;
  private final Policy policy;
  private final Set<Tree> checked = Collections.newSetFromMap(new IdentityHashMap<>());

  MainCodeChecker(JavacTask task, Policy policy) {
    this.trees = Trees.instance(task);
    this.model = new ModelElements(task.getElements(), task.getTypes());
    this.policy = policy;
  }

  void check(CompilationUnitTree unit, TypeElement type) {
    TreePath path = trees.getPath(type);
    if (path == null || path.getCompilationUnit() != unit) {
      return;
    }
    new Scanner(unit).scan(path, null);
  }

  private final class Scanner extends TreePathScanner<Void, Void> {
    private final CompilationUnitTree unit;

    Scanner(CompilationUnitTree unit) {
      this.unit = unit;
    }

    @Override
    public Void visitClass(ClassTree tree, Void unused) {
      checkDeclaration(tree.getModifiers());
      return super.visitClass(tree, unused);
    }

    @Override
    public Void visitMethod(MethodTree tree, Void unused) {
      checkDeclaration(tree.getModifiers());
      return super.visitMethod(tree, unused);
    }

    @Override
    public Void visitVariable(VariableTree tree, Void unused) {
      checkDeclaration(tree.getModifiers());
      return super.visitVariable(tree, unused);
    }

    private void checkDeclaration(ModifiersTree modifiers) {
      if (!checked.add(getCurrentPath().getLeaf())) {
        return;
      }
      Element element = trees.getElement(getCurrentPath());
      if (element == null) {
        return;
      }
      AnnotationMirror annotation = annotation(element, GlassBoxSpec.ANNOTATION_TYPE);
      if (annotation == null) {
        return;
      }
      ElementInfo info = model.describe(element);
      if (info == null) {
        return;
      }
      Diagnostics diagnostics = new Diagnostics(policy);
      GlassBoxSpec spec = GlassBoxSpec.parse(values(annotation), info, diagnostics);
      boolean openable = DeclarationValidator.validate(info, spec, diagnostics);
      if (DeclarationValidator.unsupportedReason(info).isEmpty()) {
        // The audit sits on the element itself; a type's audit does not cover its members.
        AnnotationMirror audit = annotation(element, GlassBoxAuditSpec.ANNOTATION_TYPE);
        DeclarationValidator.checkAudit(
            info, audit == null ? null : GlassBoxAuditSpec.parse(values(audit)), diagnostics);
      }
      if (openable && element instanceof TypeElement type && !spec.selectsMembers()) {
        hintImplicitConstructor(type, spec, info, diagnostics);
      }
      Tree target = annotationTree(modifiers, element, annotation);
      for (Diagnostic diagnostic : diagnostics.all()) {
        trees.printMessage(
            kind(diagnostic), "[" + diagnostic.rule() + "] " + diagnostic.message(), target, unit);
      }
    }

    private void hintImplicitConstructor(
        TypeElement type, GlassBoxSpec spec, ElementInfo info, Diagnostics diagnostics) {
      ExecutableElement constructor = model.implicitConstructor(type);
      if (constructor != null && spec.visibility().isWiderThan(model.visibility(constructor))) {
        diagnostics.report(
            RuleId.GB0111,
            info,
            "the implicit constructor stays "
                + model.visibility(constructor).keyword()
                + "; add constructors = true to open it as well");
      }
    }

    private Tree annotationTree(ModifiersTree modifiers, Element element, AnnotationMirror mirror) {
      for (AnnotationTree annotation : modifiers.getAnnotations()) {
        Element annotationType =
            trees.getElement(new TreePath(getCurrentPath(), annotation.getAnnotationType()));
        if (annotationType != null
            && annotationType.equals(mirror.getAnnotationType().asElement())) {
          return annotation;
        }
      }
      Tree declaration = trees.getTree(element);
      return declaration != null ? declaration : getCurrentPath().getLeaf();
    }
  }

  private static @Nullable AnnotationMirror annotation(Element element, String name) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      Element type = mirror.getAnnotationType().asElement();
      if (type instanceof TypeElement typeElement
          && typeElement.getQualifiedName().contentEquals(name)) {
        return mirror;
      }
    }
    return null;
  }

  private static Map<String, Object> values(AnnotationMirror mirror) {
    Map<String, Object> values = new LinkedHashMap<>();
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        mirror.getElementValues().entrySet()) {
      Object value = entry.getValue().getValue();
      if (value instanceof List<?> list) {
        List<String> items = new ArrayList<>(list.size());
        for (Object item : list) {
          items.add(String.valueOf(((AnnotationValue) item).getValue()));
        }
        value = items;
      }
      values.put(entry.getKey().getSimpleName().toString(), value);
    }
    return values;
  }

  private static Kind kind(Diagnostic diagnostic) {
    return switch (diagnostic.severity()) {
      case ERROR -> Kind.ERROR;
      case WARN -> Kind.WARNING;
      default -> Kind.NOTE;
    };
  }
}
