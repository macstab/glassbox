/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.IAnnotationBinding;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMemberValuePairBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.Name;
import org.eclipse.jdt.core.dom.NodeFinder;
import org.jspecify.annotations.Nullable;

/**
 * The members a test cannot access yet that GlassBox can open, after {@code value.}: completion
 * offers them below the accessible ones, and choosing one opens it like the quick fix on the access
 * error ({@link GlassBoxFixes#forAccessError}). Members opened already are left out; the compiler
 * with the GlassBox agent offers them itself.
 */
public final class GlassBoxCompletions {

  /**
   * A member to offer.
   *
   * @param name its name
   * @param method {@code true} for a method
   * @param parameters the parameter types of a method, as {@code (int, String)}; empty for a field
   * @param type the field type or the return type
   * @param how {@code @GlassBox} or {@code @GlassBoxFor}, how choosing it opens it
   */
  public record Item(String name, boolean method, String parameters, String type, String how) {}

  private GlassBoxCompletions() {}

  /**
   * The members to offer after the dot at {@code dot}.
   *
   * @param unit the test unit, parsed with bindings
   * @param dot the offset of the dot after the qualifier
   * @param project the project
   * @return the members, fields first, each name once
   */
  public static List<Item> notOpened(CompilationUnit unit, int dot, GlassBoxFixes.Project project) {
    Expression qualifier = qualifierBefore(unit, dot);
    if (qualifier == null) {
      return List.of();
    }
    boolean statics = false;
    ITypeBinding type = qualifier.resolveTypeBinding();
    if (qualifier instanceof Name name && name.resolveBinding() instanceof ITypeBinding named) {
      type = named;
      statics = true;
    }
    ITypeBinding testClass = enclosingType(qualifier);
    if (type == null || testClass == null || type.isArray() || type.isPrimitive()) {
      return List.of();
    }
    List<Item> fields = new ArrayList<>();
    List<Item> methods = new ArrayList<>();
    // Recorded before offer(), not after: a member a subclass already declares (whether or not
    // it is offered itself) hides a same-named one further up, so that one must not be offered
    // either; opening it would annotate a member a test never actually reaches.
    Set<String> seen = new HashSet<>();
    for (ITypeBinding current = type.getErasure();
        current != null;
        current = current.getSuperclass()) {
      for (IVariableBinding field : current.getDeclaredFields()) {
        if (!seen.add(field.getName())) {
          continue;
        }
        Item item = offer(field, statics, testClass, qualifier, project);
        if (item != null) {
          fields.add(item);
        }
      }
      for (IMethodBinding method : current.getDeclaredMethods()) {
        if (method.isConstructor() || method.isSynthetic()) {
          continue;
        }
        if (!seen.add(method.getName() + parameterList(method))) {
          continue;
        }
        Item item = offer(method, statics, testClass, qualifier, project);
        if (item != null) {
          methods.add(item);
        }
      }
    }
    List<Item> result = new ArrayList<>(fields);
    result.addAll(methods);
    return result;
  }

  private static @Nullable Item offer(
      IBinding member,
      boolean statics,
      ITypeBinding testClass,
      Expression place,
      GlassBoxFixes.Project project) {
    int modifiers = member.getModifiers();
    if (statics && !Modifier.isStatic(modifiers) || accessible(member, testClass)) {
      return null;
    }
    ITypeBinding owner = Openers.owner(member);
    if (owner == null) {
      return null;
    }
    Openers.Way way = Openers.way(member, project.originOf(owner.getErasure()));
    if (way == Openers.Way.GLASSBOX && (hasGlassBox(member) || selectedOnClass(owner, member))) {
      // Opened already: the compiler with the agent offers it, or its rules leave it closed.
      return null;
    }
    // Declared already for this test class: opening it changes nothing. A read-only check
    // (Openers.isAlreadyOpenFor), not the trial rewrite openWithGlassBoxFor needs: completion
    // probes every member of a type this way, often many for one dot.
    if (way == Openers.Way.GLASSBOX_FOR && Openers.isAlreadyOpenFor(place, member)) {
      return null;
    }
    if (way == Openers.Way.NONE) {
      return null;
    }
    String how = way == Openers.Way.GLASSBOX ? "@GlassBox" : "@GlassBoxFor";
    if (member instanceof IMethodBinding method) {
      return new Item(
          method.getName(), true, parameterList(method), method.getReturnType().getName(), how);
    }
    IVariableBinding field = (IVariableBinding) member;
    return new Item(field.getName(), false, "", field.getType().getName(), how);
  }

  /** {@code (int, String)}, the parameter types of {@code method}, also used as part of its key. */
  private static String parameterList(IMethodBinding method) {
    List<String> parameters = new ArrayList<>();
    for (ITypeBinding parameter : method.getParameterTypes()) {
      parameters.add(parameter.getName());
    }
    return "(" + String.join(", ", parameters) + ")";
  }

  /** Java's own access rules, from code in {@code testClass}. */
  private static boolean accessible(IBinding member, ITypeBinding testClass) {
    ITypeBinding owner = Openers.owner(member);
    if (owner == null) {
      return true;
    }
    int modifiers = member.getModifiers();
    if (Modifier.isPublic(modifiers) && Modifier.isPublic(owner.getModifiers())) {
      return true;
    }
    if (Modifier.isPrivate(modifiers)) {
      return outermost(owner).isEqualTo(outermost(testClass));
    }
    boolean samePackage =
        owner.getPackage() != null
            && testClass.getPackage() != null
            && owner.getPackage().getName().equals(testClass.getPackage().getName());
    if (samePackage || Modifier.isPublic(modifiers)) {
      return true;
    }
    if (Modifier.isProtected(modifiers)) {
      for (ITypeBinding type = testClass; type != null; type = type.getSuperclass()) {
        if (type.getErasure().isEqualTo(owner.getErasure())) {
          return true;
        }
      }
    }
    return false;
  }

  private static boolean hasGlassBox(IBinding binding) {
    for (IAnnotationBinding annotation : binding.getAnnotations()) {
      if (Openers.GLASSBOX.equals(annotation.getAnnotationType().getQualifiedName())) {
        return true;
      }
    }
    return false;
  }

  /**
   * Tells whether the {@code @GlassBox} of the member's class selects it, as the agents decide: a
   * class-level {@code @GlassBox} opens only the members its {@code all}, {@code fields} or {@code
   * methods} select.
   */
  private static boolean selectedOnClass(ITypeBinding owner, IBinding member) {
    String selector = member instanceof IMethodBinding ? "methods" : "fields";
    for (IAnnotationBinding annotation : owner.getAnnotations()) {
      if (Openers.GLASSBOX.equals(annotation.getAnnotationType().getQualifiedName())) {
        for (IMemberValuePairBinding pair : annotation.getDeclaredMemberValuePairs()) {
          if ((pair.getName().equals("all") || pair.getName().equals(selector))
              && Boolean.TRUE.equals(pair.getValue())) {
            return true;
          }
        }
      }
    }
    return false;
  }

  private static ITypeBinding outermost(ITypeBinding type) {
    ITypeBinding result = type.getErasure();
    while (result.getDeclaringClass() != null) {
      result = result.getDeclaringClass();
    }
    return result;
  }

  /**
   * The expression that ends at the dot: {@code calc} in {@code calc.}, {@code a.b} in {@code
   * a.b.}.
   */
  private static @Nullable Expression qualifierBefore(CompilationUnit unit, int dot) {
    Expression result = null;
    for (ASTNode node = NodeFinder.perform(unit, dot - 1, 0);
        node != null;
        node = node.getParent()) {
      if (node instanceof Expression expression
          && expression.getStartPosition() + expression.getLength() == dot) {
        result = expression;
      } else if (node.getStartPosition() + node.getLength() > dot && result != null) {
        break;
      }
    }
    return result;
  }

  private static @Nullable ITypeBinding enclosingType(ASTNode node) {
    for (ASTNode current = node; current != null; current = current.getParent()) {
      if (current instanceof org.eclipse.jdt.core.dom.AbstractTypeDeclaration type) {
        return type.resolveBinding();
      }
    }
    return null;
  }
}
