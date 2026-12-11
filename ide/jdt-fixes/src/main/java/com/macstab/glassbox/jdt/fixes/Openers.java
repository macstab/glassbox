/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.Annotation;
import org.eclipse.jdt.core.dom.BodyDeclaration;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.Expression;
import org.eclipse.jdt.core.dom.FieldAccess;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.IAnnotationBinding;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMemberValuePairBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.QualifiedName;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SingleVariableDeclaration;
import org.eclipse.jdt.core.dom.TypeDeclaration;
import org.eclipse.jdt.core.dom.VariableDeclarationExpression;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.eclipse.jdt.core.dom.VariableDeclarationStatement;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.GlassBoxForSource;
import com.macstab.glassbox.rules.OpeningSuggestions;
import com.macstab.glassbox.rules.Policy;

/**
 * Opens an element for test code on the Eclipse DOM, as the IntelliJ plugin does on PSI:
 * {@code @GlassBox} on an element of the main code, {@code @GlassBoxFor} in the test class for a
 * library class, extending an existing declaration.
 */
public final class Openers {

  /** Qualified name of {@code @GlassBox}. */
  public static final String GLASSBOX = "com.macstab.glassbox.GlassBox";

  /** Qualified name of the {@code Risk} of a {@code @GlassBoxFor} declaration. */
  static final String RISK = "com.macstab.glassbox.api.Risk";

  /** Qualified name of the {@code Conflict} a {@code @GlassBoxFor} declaration accepts. */
  static final String CONFLICT = "com.macstab.glassbox.api.Conflict";

  /** Qualified name of {@code @GlassBoxFor}. */
  public static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";

  /** How an element can be opened. */
  public enum Way {
    /** {@code @GlassBox} in the main sources. */
    GLASSBOX,
    /** {@code @GlassBoxFor} in the test class. */
    GLASSBOX_FOR,
    /** Not at all: a JDK class, an interface member, an enum constructor. */
    NONE
  }

  /** Where a declaring type comes from, as the IDE knows it. */
  public enum Origin {
    /** Main sources of the project. */
    MAIN_SOURCE,
    /** Test sources of the project. */
    TEST_SOURCE,
    /** A jar or another project. */
    LIBRARY
  }

  private Openers() {}

  /**
   * Tells how an element can be opened.
   *
   * @param target the binding of the element
   * @param origin where its declaring type comes from
   * @return the way
   */
  public static Way way(IBinding target, Origin origin) {
    ITypeBinding owner = owner(target);
    if (owner == null) {
      return Way.NONE;
    }
    String name = owner.getErasure().getQualifiedName();
    if (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk.")) {
      return Way.NONE;
    }
    if (target instanceof IMethodBinding method && method.isConstructor() && owner.isEnum()) {
      return Way.NONE;
    }
    return switch (origin) {
      case MAIN_SOURCE -> Way.GLASSBOX;
      case LIBRARY -> Way.GLASSBOX_FOR;
      case TEST_SOURCE -> Way.NONE;
    };
  }

  /**
   * Puts {@code @GlassBox} on the declaration of an element in its own compilation unit, with what
   * the project's policy and the opening's conflicts require.
   *
   * @param session the changes of the unit that declares the element
   * @param target the binding of the element
   * @param project the project, for its policy and the conflicts
   * @return {@code false} if the declaration is not in the unit or is annotated already
   */
  public static boolean openWithGlassBox(
      Session session, IBinding target, GlassBoxFixes.Project project) {
    return openWithGlassBox(session, target, null, false, project);
  }

  /**
   * Puts {@code @GlassBox} on the declaration of an element for the test class {@code testClass},
   * with a first reason (which test needs the access) and, if {@code onlyThisTestClass}, restricted
   * to that test class with {@code testClasses}. The author refines the reason. Where the policy or
   * a conflict requires a reason, an empty one is left for the author to fill instead (see {@link
   * OpeningSuggestions#glassBox}).
   *
   * @param session the changes of the unit that declares the element
   * @param target the binding of the element
   * @param testClass the simple name of the test class that uses it, or {@code null} for none
   * @param onlyThisTestClass whether only that test class may use it
   * @param project the project, for its policy and the conflicts
   * @return {@code false} if the declaration is not in the unit or is annotated already
   */
  public static boolean openWithGlassBox(
      Session session,
      IBinding target,
      @Nullable String testClass,
      boolean onlyThisTestClass,
      GlassBoxFixes.Project project) {
    ASTNode declaration = session.unit().findDeclaringNode(declarationBinding(target).getKey());
    if (declaration instanceof VariableDeclarationFragment fragment
        && fragment.getParent() instanceof FieldDeclaration field) {
      declaration = field;
    }
    if (!(declaration instanceof BodyDeclaration body)) {
      return false;
    }
    for (Object modifier : body.modifiers()) {
      if (modifier instanceof Annotation annotation && isGlassBox(annotation)) {
        return false;
      }
    }
    session.annotate(
        body,
        OpeningSuggestions.glassBox(
            session.typeName(GLASSBOX),
            testClass == null ? null : OpeningSuggestions.usedDirectlyBy(testClass),
            testClass != null && onlyThisTestClass ? regex(testClass) : null,
            project.policy(),
            Conflicts.ofGlassBox(target, session.unit(), project)));
    return true;
  }

  /**
   * The simple name of the top-level class around {@code place}: the test class.
   *
   * @param place a node of the test unit
   * @return the name, or {@code null} outside a type
   */
  public static @Nullable String testClassName(ASTNode place) {
    ASTNode top = null;
    for (ASTNode node = place; node != null; node = node.getParent()) {
      if (node instanceof AbstractTypeDeclaration type
          && type.getParent() instanceof CompilationUnit) {
        top = type;
      }
    }
    return top == null ? null : ((AbstractTypeDeclaration) top).getName().getIdentifier();
  }

  /**
   * Tells whether an element looks like a secret: its name, or a {@code char[]} field.
   *
   * @param target the binding of the element
   * @return {@code true} for a suggested risk {@code HIGH}
   */
  static boolean looksSecret(IBinding target) {
    return OpeningSuggestions.looksSecret(target.getName())
        || target instanceof IVariableBinding field
            && "char[]".equals(field.getType().getQualifiedName());
  }

  /** {@code text} as a regular expression that matches exactly it. */
  static String regex(String text) {
    return OpeningSuggestions.regex(text);
  }

  /**
   * Declares {@code @GlassBoxFor} for an element of a library used at {@code place}.
   *
   * @param session the changes of the test unit
   * @param place where the element is used
   * @param target the binding of the element
   * @param policy the project's policy
   * @return {@code false} if nothing needs to change
   */
  public static boolean openWithGlassBoxFor(
      Session session, ASTNode place, IBinding target, Policy policy) {
    return openWithGlassBoxFor(session, place, target, null, policy);
  }

  /**
   * As {@link #openWithGlassBoxFor(Session, ASTNode, IBinding, Policy)}; a new declaration also
   * gets a first reason (which test needs the access) and, for what looks like a secret, the risk
   * {@code HIGH}. The author refines both.
   *
   * @param session the changes of the test unit
   * @param place where the element is used
   * @param target the binding of the element
   * @param policy the project's policy
   * @return {@code false} if nothing needs to change
   */
  public static boolean openWithGlassBoxForSuggested(
      Session session, ASTNode place, IBinding target, Policy policy) {
    return openWithGlassBoxFor(session, place, List.of(target), null, true, policy);
  }

  /**
   * Declares {@code @GlassBoxFor} for an element reached through {@code receiver}, for example the
   * first argument of a reflection utility.
   *
   * @param session the changes of the test unit
   * @param place where the element is used
   * @param target the binding of the element
   * @param receiver the object the access goes through, if known
   * @param policy the project's policy
   * @return {@code false} if nothing needs to change
   */
  public static boolean openWithGlassBoxFor(
      Session session,
      ASTNode place,
      IBinding target,
      @Nullable Expression receiver,
      Policy policy) {
    return openWithGlassBoxFor(session, place, List.of(target), receiver, policy);
  }

  /**
   * Declares {@code @GlassBoxFor} for one or more elements reached through {@code receiver}, for
   * example the member a reflective call opens and the non-public classes around it. Targets that
   * share the same declaring type are merged into one declaration, so opening several of them
   * (reflection adds every non-public enclosing class) writes one annotation instead of several
   * competing ones.
   *
   * @param session the changes of the test unit
   * @param place where the elements are used
   * @param targets the bindings of the elements, grouped internally by their declaring type
   * @param receiver the object the access goes through, if known
   * @param policy the project's policy
   * @return {@code false} if nothing needs to change
   */
  public static boolean openWithGlassBoxFor(
      Session session,
      ASTNode place,
      List<IBinding> targets,
      @Nullable Expression receiver,
      Policy policy) {
    return openWithGlassBoxFor(session, place, targets, receiver, false, policy);
  }

  /**
   * Whether {@code target}, reached at {@code place}, is already covered by a {@code @GlassBoxFor}
   * reachable from there: read-only, unlike {@link #openWithGlassBoxFor}, which builds a trial
   * rewrite to find out. Completion asks this for every member of a type, often many for one place,
   * where a rewrite each time would be wasteful.
   *
   * @param place where the element is used, doubling as the receiver {@link #qualifierDeclaration}
   *     reads, the same way the callers of {@code openWithGlassBoxFor} that pass it twice do
   * @param target the binding of the element
   * @return {@code true} if an existing declaration already selects it
   */
  public static boolean isAlreadyOpenFor(Expression place, IBinding target) {
    ITypeBinding owner =
        target instanceof ITypeBinding type ? declaringOrSelf(type) : owner(target);
    TypeDeclaration testClass = enclosingNamedClass(place);
    if (owner == null || testClass == null) {
      return false;
    }
    ASTNode declaring = qualifierDeclaration(place, place, owner, testClass);
    boolean onClass = declaring == null;
    Annotation existing = declarationFor(onClass ? testClass : declaring, owner, onClass);
    if (existing == null) {
      return false;
    }
    IAnnotationBinding binding = existing.resolveAnnotationBinding();
    if (binding == null) {
      return false;
    }
    String attribute;
    String pattern;
    if (target instanceof ITypeBinding nested
        && !nested.getErasure().isEqualTo(owner.getErasure())) {
      attribute = "types";
      pattern = GlassBoxForSource.exactly(nested.getName());
    } else {
      attribute = attributeFor(target);
      pattern = patternFor(target);
    }
    boolean hasPattern = false;
    for (IMemberValuePairBinding pair : binding.getDeclaredMemberValuePairs()) {
      if (!GlassBoxForSource.PATTERN_ATTRIBUTES.contains(pair.getName())) {
        continue;
      }
      hasPattern = true;
      if (attribute != null
          && attribute.equals(pair.getName())
          && selects(pair.getValue(), pattern)) {
        return true;
      }
    }
    // No pattern at all on the existing declaration: it selects everything already.
    return !hasPattern;
  }

  /** Whether {@code pattern} is among the {@code String}s of a member value pair's value. */
  private static boolean selects(@Nullable Object value, @Nullable String pattern) {
    if (pattern == null) {
      return false;
    }
    Object[] items = value instanceof Object[] array ? array : new Object[] {value};
    for (Object item : items) {
      if (pattern.equals(item)) {
        return true;
      }
    }
    return false;
  }

  private static boolean openWithGlassBoxFor(
      Session session,
      ASTNode place,
      List<IBinding> targets,
      @Nullable Expression receiver,
      boolean suggest,
      Policy policy) {
    Map<String, List<IBinding>> groups = new LinkedHashMap<>();
    for (IBinding target : targets) {
      ITypeBinding owner =
          target instanceof ITypeBinding type ? declaringOrSelf(type) : owner(target);
      if (owner != null) {
        groups.computeIfAbsent(owner.getErasure().getKey(), k -> new ArrayList<>()).add(target);
      }
    }
    boolean changed = false;
    for (List<IBinding> group : groups.values()) {
      changed |= openGroupWithGlassBoxFor(session, place, receiver, group, suggest, policy);
    }
    return changed;
  }

  /** Writes one merged {@code @GlassBoxFor} declaration for the targets of one declaring type. */
  private static boolean openGroupWithGlassBoxFor(
      Session session,
      ASTNode place,
      @Nullable Expression receiver,
      List<IBinding> group,
      boolean suggest,
      Policy policy) {
    IBinding first = group.get(0);
    ITypeBinding owner = first instanceof ITypeBinding type ? declaringOrSelf(type) : owner(first);
    TypeDeclaration testClass = enclosingNamedClass(place);
    if (owner == null || testClass == null) {
      return false;
    }
    ASTNode declaring = qualifierDeclaration(place, receiver, owner, testClass);
    boolean onClass = declaring == null;
    if (onClass) {
      declaring = testClass;
    }
    Annotation existing = declarationFor(declaring, owner, onClass);
    // A framework conflict is accepted right away, with a reason left for the author to fill.
    boolean framework = group.stream().anyMatch(target -> Conflicts.framework(target, policy));
    boolean reasonRequired =
        OpeningSuggestions.requiredAttributes(policy, framework).contains("value");
    GlassBoxForSource.Declaration declaration = new GlassBoxForSource.Declaration();
    if (existing != null) {
      read(existing, declaration, session);
    } else {
      if (onClass) {
        declaration.attribute("type", session.typeName(owner) + ".class");
      }
      String reasonTest = suggest ? testClassName(place) : null;
      if (reasonRequired) {
        declaration.attribute("reason", "\"\"");
      } else if (reasonTest != null) {
        declaration.attribute(
            "reason", GlassBoxForSource.literal(OpeningSuggestions.usedDirectlyBy(reasonTest)));
      }
      if (suggest && group.stream().anyMatch(Openers::looksSecret)) {
        declaration.attribute("risk", session.typeName(RISK) + ".HIGH");
      }
      if (framework) {
        declaration.attribute("accept", session.typeName(CONFLICT) + ".FRAMEWORK");
      }
    }
    // A pattern declared already changes nothing; then there is nothing to do.
    String before = declaration.toSource(GLASSBOX_FOR);
    for (IBinding target : group) {
      String attribute = attributeFor(target);
      String pattern = patternFor(target);
      if (attribute != null && pattern != null && !(existing != null && declaration.selectsAll())) {
        declaration.pattern(attribute, pattern);
      }
      if (target instanceof ITypeBinding nested
          && !nested.getErasure().isEqualTo(owner.getErasure())) {
        declaration.pattern("types", GlassBoxForSource.exactly(nested.getName()));
      }
    }
    boolean changed = existing == null || !declaration.toSource(GLASSBOX_FOR).equals(before);
    if (!changed) {
      return false;
    }
    if (existing != null) {
      extendRequirements(existing, declaration, session, framework, reasonRequired);
    }
    String text = declaration.toSource(session.typeName(GLASSBOX_FOR));
    if (existing != null) {
      Annotation created =
          (Annotation) session.rewrite().createStringPlaceholder(text, ASTNode.NORMAL_ANNOTATION);
      session.rewrite().replace(existing, created, null);
    } else {
      session.annotate(declaring, text);
    }
    return true;
  }

  /**
   * What an extended declaration needs for its new members: the framework conflict among its
   * accepted ones, and a reason to fill where it has none.
   */
  private static void extendRequirements(
      Annotation existing,
      GlassBoxForSource.Declaration declaration,
      Session session,
      boolean framework,
      boolean reasonRequired) {
    IAnnotationBinding binding = existing.resolveAnnotationBinding();
    if (binding == null) {
      return;
    }
    List<String> accepted = new ArrayList<>();
    boolean hasReason = false;
    for (IMemberValuePairBinding pair : binding.getDeclaredMemberValuePairs()) {
      if (pair.getName().equals("reason")) {
        hasReason = true;
      } else if (pair.getName().equals("accept")) {
        Object value = pair.getValue();
        for (Object item : value instanceof Object[] array ? array : new Object[] {value}) {
          if (item instanceof IVariableBinding constant) {
            accepted.add(constant.getName());
          }
        }
      }
    }
    if (reasonRequired && !hasReason) {
      declaration.attribute("reason", "\"\"");
    }
    if (framework && !accepted.contains("FRAMEWORK")) {
      accepted.add("FRAMEWORK");
      String conflict = session.typeName(CONFLICT);
      List<String> names = accepted.stream().map(name -> conflict + "." + name).toList();
      declaration.attribute(
          "accept", names.size() == 1 ? names.get(0) : "{" + String.join(", ", names) + "}");
    }
  }

  /** The type whose members the binding belongs to; for a type, its enclosing type or itself. */
  static @Nullable ITypeBinding owner(IBinding target) {
    if (target instanceof IMethodBinding method) {
      return method.getDeclaringClass();
    }
    if (target instanceof IVariableBinding variable && variable.isField()) {
      return variable.getDeclaringClass();
    }
    if (target instanceof ITypeBinding type) {
      return type.getDeclaringClass() != null ? type.getDeclaringClass() : type;
    }
    return null;
  }

  /**
   * The declaration binding: for a member of a parameterized type or a generic method invocation,
   * {@code findDeclaringNode} only recognizes the key of the generic declaration, not of the
   * parameterized or inferred binding resolved at the place of use.
   */
  private static IBinding declarationBinding(IBinding target) {
    if (target instanceof IVariableBinding variable) {
      return variable.getVariableDeclaration();
    }
    if (target instanceof IMethodBinding method) {
      return method.getMethodDeclaration();
    }
    if (target instanceof ITypeBinding type) {
      return type.getTypeDeclaration();
    }
    return target;
  }

  private static ITypeBinding declaringOrSelf(ITypeBinding type) {
    return type.getDeclaringClass() != null
        ? type.getDeclaringClass().getErasure()
        : type.getErasure();
  }

  private static @Nullable String attributeFor(IBinding target) {
    if (target instanceof IVariableBinding) {
      return "fields";
    }
    if (target instanceof IMethodBinding method) {
      return method.isConstructor() ? "constructors" : "methods";
    }
    return null;
  }

  /** A pattern that matches exactly this member. */
  static @Nullable String patternFor(IBinding target) {
    if (target instanceof IMethodBinding method && method.isConstructor()) {
      List<String> types = new ArrayList<>();
      for (ITypeBinding parameter : method.getParameterTypes()) {
        types.add(parameter.getErasure().getQualifiedName());
      }
      return GlassBoxForSource.constructor(types);
    }
    return target instanceof ITypeBinding ? null : GlassBoxForSource.exactly(target.getName());
  }

  /** The declaration of the field or variable the access goes through, if its type is the owner. */
  private static @Nullable ASTNode qualifierDeclaration(
      ASTNode place, @Nullable Expression receiver, ITypeBinding owner, TypeDeclaration testClass) {
    Expression qualifier = receiver != null ? receiver : qualifierOf(place);
    if (!(qualifier instanceof SimpleName name)
        || !(name.resolveBinding() instanceof IVariableBinding variable)
        || variable.getType() == null
        || !variable.getType().getErasure().isEqualTo(owner.getErasure())) {
      return null;
    }
    ASTNode declaration =
        place.getRoot() instanceof CompilationUnit unit ? unit.findDeclaringNode(variable) : null;
    if (declaration instanceof VariableDeclarationFragment fragment) {
      ASTNode holder = fragment.getParent();
      if (holder instanceof FieldDeclaration field && field.getParent() == testClass) {
        return field;
      }
      if (holder instanceof VariableDeclarationStatement
          || holder instanceof VariableDeclarationExpression) {
        return isInside(holder, testClass) ? holder : null;
      }
    }
    if (declaration instanceof SingleVariableDeclaration parameter
        && isInside(parameter, testClass)) {
      return parameter;
    }
    return null;
  }

  /** The expression a member access goes through: {@code client} in {@code client.reset()}. */
  private static @Nullable Expression qualifierOf(ASTNode place) {
    ASTNode parent = place.getParent();
    if (parent instanceof QualifiedName qualified && qualified.getName() == place) {
      return qualified.getQualifier();
    }
    if (parent instanceof FieldAccess access && access.getName() == place) {
      return access.getExpression();
    }
    if (parent instanceof MethodInvocation call && call.getName() == place) {
      return call.getExpression();
    }
    return null;
  }

  private static boolean isInside(ASTNode node, ASTNode ancestor) {
    for (ASTNode current = node; current != null; current = current.getParent()) {
      if (current == ancestor) {
        return true;
      }
    }
    return false;
  }

  private static @Nullable Annotation declarationFor(
      ASTNode declaring, ITypeBinding owner, boolean onClass) {
    for (Object modifier : modifiers(declaring)) {
      if (!(modifier instanceof Annotation annotation) || !isGlassBoxFor(annotation)) {
        continue;
      }
      if (!onClass) {
        return annotation;
      }
      IAnnotationBinding binding = annotation.resolveAnnotationBinding();
      if (binding == null) {
        continue;
      }
      for (IMemberValuePairBinding pair : binding.getDeclaredMemberValuePairs()) {
        if (pair.getName().equals("type")
            && pair.getValue() instanceof ITypeBinding type
            && type.getErasure().isEqualTo(owner.getErasure())) {
          return annotation;
        }
        if (pair.getName().equals("typeName")
            && pair.getValue() instanceof String binary
            && binary.replace('$', '.').equals(owner.getErasure().getQualifiedName())) {
          return annotation;
        }
      }
    }
    return null;
  }

  private static void read(
      Annotation annotation, GlassBoxForSource.Declaration declaration, Session session) {
    IAnnotationBinding binding = annotation.resolveAnnotationBinding();
    if (binding == null) {
      return;
    }
    for (IMemberValuePairBinding pair : binding.getDeclaredMemberValuePairs()) {
      String name = pair.getName();
      Object value = pair.getValue();
      if (GlassBoxForSource.PATTERN_ATTRIBUTES.contains(name)) {
        Object[] items = value instanceof Object[] array ? array : new Object[] {value};
        for (Object item : items) {
          if (item instanceof String text) {
            declaration.pattern(name, text);
          }
        }
      } else if (value instanceof ITypeBinding type) {
        declaration.attribute(name, session.typeName(type) + ".class");
      } else if (value instanceof String text) {
        declaration.attribute(name, GlassBoxForSource.literal(text));
      } else if (value instanceof Boolean flag) {
        declaration.attribute(name, flag.toString());
      } else if (value instanceof IVariableBinding constant) {
        declaration.attribute(
            name, session.typeName(constant.getDeclaringClass()) + "." + constant.getName());
      } else if (value instanceof Object[] constants) {
        List<String> names = new ArrayList<>();
        for (Object item : constants) {
          if (item instanceof IVariableBinding constant) {
            names.add(session.typeName(constant.getDeclaringClass()) + "." + constant.getName());
          }
        }
        declaration.attribute(
            name, names.size() == 1 ? names.get(0) : "{" + String.join(", ", names) + "}");
      }
    }
  }

  /** The innermost named, non-local class around a node: the declaring test class. */
  static @Nullable TypeDeclaration enclosingNamedClass(ASTNode node) {
    for (ASTNode current = node; current != null; current = current.getParent()) {
      if (current instanceof TypeDeclaration type && !type.isLocalTypeDeclaration()) {
        return type;
      }
    }
    return null;
  }

  static boolean isGlassBox(Annotation annotation) {
    ITypeBinding type = annotation.resolveTypeBinding();
    return type != null && GLASSBOX.equals(type.getQualifiedName());
  }

  static boolean isGlassBoxFor(Annotation annotation) {
    ITypeBinding type = annotation.resolveTypeBinding();
    return type != null && GLASSBOX_FOR.equals(type.getQualifiedName());
  }

  private static List<?> modifiers(ASTNode declaring) {
    if (declaring instanceof BodyDeclaration body) {
      return body.modifiers();
    }
    if (declaring instanceof VariableDeclarationStatement statement) {
      return statement.modifiers();
    }
    if (declaring instanceof VariableDeclarationExpression expression) {
      return expression.modifiers();
    }
    if (declaring instanceof SingleVariableDeclaration parameter) {
      return parameter.modifiers();
    }
    return List.of();
  }
}
