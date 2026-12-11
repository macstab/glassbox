/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.ExpressionMethodReference;
import org.eclipse.jdt.core.dom.IAnnotationBinding;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.SuperMethodInvocation;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.Policy;

/**
 * The conflicts an opening causes that the IDE can tell cheaply and for certain, so a new
 * declaration accepts them right away and passes the build: a framework annotation on the element
 * or its class ({@code GB0302}), and a subclass of the project that would take over the method once
 * it is opened ({@code GB0301}). What it cannot tell for certain, it leaves to the build: default
 * methods of interfaces, calls from other classes of the package.
 */
final class Conflicts {

  private Conflicts() {}

  /**
   * The conflicts of opening an element of the project's main code with {@code @GlassBox}.
   *
   * @param target the element
   * @param ownerUnit the unit that declares it, for the calls of the method
   * @param project the project, for the subclasses
   * @return the conflicts to accept
   */
  static Set<ConflictKind> ofGlassBox(
      IBinding target, CompilationUnit ownerUnit, GlassBoxFixes.Project project) {
    Set<ConflictKind> conflicts = EnumSet.noneOf(ConflictKind.class);
    if (framework(target, project.policy())) {
      conflicts.add(ConflictKind.FRAMEWORK);
    }
    if (target instanceof IMethodBinding method && overridden(method, ownerUnit, project)) {
      conflicts.add(ConflictKind.OVERRIDE);
    }
    return conflicts;
  }

  /**
   * Whether the element or its class carries an annotation of a framework ({@code GB0302}); for a
   * type, its own annotations.
   *
   * @param target the element
   * @param policy the policy with the framework packages
   * @return {@code true} for a framework conflict
   */
  static boolean framework(IBinding target, Policy policy) {
    if (frameworkAnnotated(target, policy)) {
      return true;
    }
    ITypeBinding owner = target instanceof ITypeBinding ? null : Openers.owner(target);
    return owner != null && frameworkAnnotated(owner, policy);
  }

  private static boolean frameworkAnnotated(IBinding binding, Policy policy) {
    for (IAnnotationBinding annotation : binding.getAnnotations()) {
      ITypeBinding type = annotation.getAnnotationType();
      if (type != null && policy.isFrameworkAnnotation(type.getErasure().getBinaryName())) {
        return true;
      }
    }
    return false;
  }

  /**
   * Whether a subclass of the project takes over the method once it is opened ({@code GB0301}): it
   * declares an instance method with the same signature that it could not override before, and it
   * is test code (the javac plugin reports it), or the method is {@code final} (the JVM refuses the
   * subclass) or called in its own unit (the calls dispatch to the subclass).
   */
  private static boolean overridden(
      IMethodBinding target, CompilationUnit ownerUnit, GlassBoxFixes.Project project) {
    IMethodBinding method = target.getMethodDeclaration();
    int modifiers = method.getModifiers();
    if (method.isConstructor()
        || Modifier.isStatic(modifiers)
        || Modifier.isPublic(modifiers)
        || Modifier.isProtected(modifiers)) {
      return false;
    }
    ITypeBinding owner = method.getDeclaringClass();
    if (owner == null || owner.isInterface()) {
      return false;
    }
    Boolean called = null;
    for (ITypeBinding subclass : project.subclassesOf(owner)) {
      if (!declaresOverrider(subclass, method)) {
        continue;
      }
      if (project.originOf(subclass.getErasure()) == Openers.Origin.TEST_SOURCE
          || Modifier.isFinal(modifiers)) {
        return true;
      }
      if (called == null) {
        called = isCalledIn(ownerUnit, method);
      }
      if (called) {
        return true;
      }
    }
    return false;
  }

  /** Whether the subclass declares an instance method that overrides {@code method} once open. */
  private static boolean declaresOverrider(ITypeBinding subclass, IMethodBinding method) {
    boolean privateMethod = Modifier.isPrivate(method.getModifiers());
    if (!privateMethod && samePackage(subclass, method.getDeclaringClass())) {
      // Package-private in the same package: it overrides already, opening changes nothing.
      return false;
    }
    for (IMethodBinding declared : subclass.getDeclaredMethods()) {
      int modifiers = declared.getModifiers();
      if (!declared.isConstructor()
          && !Modifier.isStatic(modifiers)
          && !Modifier.isPrivate(modifiers)
          && declared.getName().equals(method.getName())
          && Arrays.equals(erasures(declared), erasures(method))) {
        return true;
      }
    }
    return false;
  }

  private static String[] erasures(IMethodBinding method) {
    return Arrays.stream(method.getMethodDeclaration().getParameterTypes())
        .map(type -> type.getErasure().getBinaryName())
        .toArray(String[]::new);
  }

  private static boolean samePackage(ITypeBinding a, @Nullable ITypeBinding b) {
    return b != null
        && a.getPackage() != null
        && b.getPackage() != null
        && a.getPackage().getName().equals(b.getPackage().getName());
  }

  /** Whether a call or method reference in the unit resolves to the method. */
  private static boolean isCalledIn(CompilationUnit unit, IMethodBinding method) {
    String key = method.getKey();
    boolean[] found = {false};
    unit.accept(
        new ASTVisitor() {
          @Override
          public boolean visit(MethodInvocation node) {
            check(node.resolveMethodBinding());
            return !found[0];
          }

          @Override
          public boolean visit(SuperMethodInvocation node) {
            check(node.resolveMethodBinding());
            return !found[0];
          }

          @Override
          public boolean visit(ExpressionMethodReference node) {
            check(node.resolveMethodBinding());
            return !found[0];
          }

          private void check(@Nullable IMethodBinding called) {
            if (called != null && key.equals(called.getMethodDeclaration().getKey())) {
              found[0] = true;
            }
          }
        });
    return found[0];
  }
}
