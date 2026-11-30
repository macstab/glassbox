/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.Annotation;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.IAnnotationBinding;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.IMemberValuePairBinding;
import org.eclipse.jdt.core.dom.IMethodBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Modifier;
import org.eclipse.jdt.core.dom.SingleVariableDeclaration;
import org.eclipse.jdt.core.dom.Type;
import org.eclipse.jdt.core.dom.VariableDeclarationExpression;
import org.eclipse.jdt.core.dom.VariableDeclarationStatement;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.Visibility;

/**
 * The declaration checks of the build, on the Eclipse DOM, for the editors: {@code @GlassBox} in
 * main code (the rule engine's {@link DeclarationValidator}, and {@code GB0111} for implicit
 * constructors), {@code @GlassBoxFor} in test code ({@code GB0203}, {@code GB0204}, {@code GB0205},
 * {@code GB0207} and the spec's own checks) and in main code ({@code GB0212}). Same rules and
 * messages as the IntelliJ plugin and the javac plugin.
 */
public final class DeclarationChecks {

  /**
   * A problem at a place of the unit.
   *
   * @param start the offset of the annotation
   * @param length its length
   * @param severity error, warning or info
   * @param message the message, with the rule id in brackets
   */
  public record Problem(int start, int length, Severity severity, String message) {}

  /**
   * A member or type opened by {@code @GlassBox} on itself, marked like IntelliJ's gutter icon.
   *
   * @param start the offset of its name
   * @param length the length of its name
   * @param message {@code Opened for tests by @GlassBox}, with the reason if there is one
   */
  public record Opened(int start, int length, String message) {}

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  private static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";

  private DeclarationChecks() {}

  /**
   * Checks the GlassBox declarations of a unit.
   *
   * @param unit the unit, parsed with bindings
   * @param test whether the unit is test code
   * @param types finds types by their binary name, for {@code typeName}
   * @param policy the project's GlassBox policy
   * @return the problems, in source order
   */
  public static List<Problem> check(
      CompilationUnit unit, boolean test, ReflectionRewriter.Types types, Policy policy) {
    List<Problem> problems = new ArrayList<>();
    unit.accept(
        new ASTVisitor() {
          @Override
          public void endVisit(org.eclipse.jdt.core.dom.NormalAnnotation node) {
            checkAnnotation(node);
          }

          @Override
          public void endVisit(org.eclipse.jdt.core.dom.MarkerAnnotation node) {
            checkAnnotation(node);
          }

          @Override
          public void endVisit(org.eclipse.jdt.core.dom.SingleMemberAnnotation node) {
            checkAnnotation(node);
          }

          private void checkAnnotation(Annotation annotation) {
            IAnnotationBinding binding = annotation.resolveAnnotationBinding();
            if (binding == null || binding.getAnnotationType() == null) {
              return;
            }
            String name = binding.getAnnotationType().getQualifiedName();
            if (GLASSBOX.equals(name) && !test) {
              glassBox(annotation, binding, policy, problems);
            } else if (GLASSBOX_FOR.equals(name)) {
              if (test) {
                glassBoxFor(annotation, binding, types, policy, problems);
              } else {
                problems.add(
                    problem(
                        annotation,
                        Severity.ERROR,
                        "[GB0212] @GlassBoxFor is GlassBox's test API; it belongs to test code"));
              }
            }
          }
        });
    problems.sort(java.util.Comparator.comparingInt(Problem::start));
    return problems;
  }

  /**
   * The members and types of a unit that carry {@code @GlassBox} themselves.
   *
   * @param unit the unit, parsed with bindings
   * @return their names and messages, in source order
   */
  public static List<Opened> opened(CompilationUnit unit) {
    List<Opened> result = new ArrayList<>();
    unit.accept(
        new ASTVisitor() {
          @Override
          public void endVisit(org.eclipse.jdt.core.dom.NormalAnnotation node) {
            mark(node);
          }

          @Override
          public void endVisit(org.eclipse.jdt.core.dom.MarkerAnnotation node) {
            mark(node);
          }

          @Override
          public void endVisit(org.eclipse.jdt.core.dom.SingleMemberAnnotation node) {
            mark(node);
          }

          private void mark(Annotation annotation) {
            IAnnotationBinding binding = annotation.resolveAnnotationBinding();
            if (binding == null
                || binding.getAnnotationType() == null
                || !GLASSBOX.equals(binding.getAnnotationType().getQualifiedName())) {
              return;
            }
            ASTNode name = name(annotation.getParent());
            if (name == null) {
              return;
            }
            Map<String, Object> values = values(binding);
            IBinding annotated = annotated(annotation);
            ElementInfo element = annotated == null ? null : describe(annotated);
            // Only what the build opens: an invalid declaration gets its problem, not a mark.
            if (values == null
                || element == null
                || !DeclarationValidator.validate(
                    element,
                    GlassBoxSpec.parse(values, element, new Diagnostics(Policy.defaults())),
                    new Diagnostics(Policy.defaults()))) {
              return;
            }
            String reason =
                values.get("value") instanceof String text && !text.isBlank() ? ": " + text : "";
            result.add(
                new Opened(
                    name.getStartPosition(),
                    name.getLength(),
                    "Opened for tests by @GlassBox" + reason));
          }
        });
    result.sort(java.util.Comparator.comparingInt(Opened::start));
    return result;
  }

  /** The name of the declaration an annotation is on. */
  private static @Nullable ASTNode name(ASTNode declaration) {
    if (declaration instanceof AbstractTypeDeclaration type) {
      return type.getName();
    }
    if (declaration instanceof MethodDeclaration method) {
      return method.getName();
    }
    if (declaration instanceof FieldDeclaration field && !field.fragments().isEmpty()) {
      return ((org.eclipse.jdt.core.dom.VariableDeclarationFragment) field.fragments().get(0))
          .getName();
    }
    if (declaration instanceof org.eclipse.jdt.core.dom.EnumConstantDeclaration constant) {
      return constant.getName();
    }
    if (declaration instanceof SingleVariableDeclaration component
        && component.getParent() instanceof org.eclipse.jdt.core.dom.RecordDeclaration) {
      return component.getName();
    }
    return null;
  }

  // ---------------------------------------------------------------- @GlassBox

  private static void glassBox(
      Annotation annotation, IAnnotationBinding binding, Policy policy, List<Problem> problems) {
    IBinding annotated = annotated(annotation);
    ElementInfo element = annotated == null ? null : describe(annotated);
    Map<String, Object> values = values(binding);
    if (element == null || values == null) {
      return;
    }
    Diagnostics diagnostics = new Diagnostics(policy);
    GlassBoxSpec spec = GlassBoxSpec.parse(values, element, diagnostics);
    boolean openable = DeclarationValidator.validate(element, spec, diagnostics);
    if (openable
        && annotated instanceof ITypeBinding type
        && annotation.getParent() instanceof AbstractTypeDeclaration declaration
        && !spec.selectsMembers()) {
      Visibility implicit = implicitConstructor(declaration, type);
      if (implicit != null && spec.visibility().isWiderThan(implicit)) {
        diagnostics.report(
            RuleId.GB0111,
            element,
            "the implicit constructor stays "
                + implicit.keyword()
                + "; add constructors = true to open it as well");
      }
    }
    for (Diagnostic diagnostic : diagnostics.all()) {
      problems.add(
          problem(
              annotation,
              diagnostic.severity(),
              "[" + diagnostic.rule() + "] " + diagnostic.message()));
    }
  }

  /**
   * The visibility of the implicit constructor (the default constructor of a class, the canonical
   * constructor of a record), or {@code null} if the type declares a constructor.
   */
  private static @Nullable Visibility implicitConstructor(
      AbstractTypeDeclaration declaration, ITypeBinding type) {
    if (type.isInterface() || type.isEnum() || type.isAnnotation()) {
      return null;
    }
    for (Object member : declaration.bodyDeclarations()) {
      if (member instanceof MethodDeclaration method && method.isConstructor()) {
        return null;
      }
    }
    return visibility(type.getModifiers());
  }

  // ------------------------------------------------------------- @GlassBoxFor

  private static void glassBoxFor(
      Annotation annotation,
      IAnnotationBinding binding,
      ReflectionRewriter.Types types,
      Policy policy,
      List<Problem> problems) {
    Map<String, Object> values = values(binding);
    if (values == null) {
      problems.add(
          problem(
              annotation,
              Severity.ERROR,
              "[GB0205] @GlassBoxFor attribute values must be literals: GlassBox reads them before"
                  + " the tests compile"));
      return;
    }
    ITypeBinding target = target(annotation, values, types, problems);
    if (target == null) {
      return;
    }
    Diagnostics diagnostics = new Diagnostics(policy);
    GlassBoxForSpec spec = GlassBoxForSpec.parse(values, "@GlassBoxFor", diagnostics);
    for (Diagnostic diagnostic : diagnostics.all()) {
      problems.add(
          problem(
              annotation,
              diagnostic.severity(),
              "[" + diagnostic.rule() + "] " + diagnostic.message()));
    }
    patterns(
        annotation,
        spec,
        target,
        "fields",
        spec.fields(),
        fields(target, false),
        fields(target, true),
        problems);
    patterns(
        annotation,
        spec,
        target,
        "methods",
        spec.methods(),
        methods(target, false),
        methods(target, true),
        problems);
    patterns(
        annotation, spec, target, "types", spec.types(), nestedTypes(target), Set.of(), problems);
  }

  private static @Nullable ITypeBinding target(
      Annotation annotation,
      Map<String, Object> values,
      ReflectionRewriter.Types types,
      List<Problem> problems) {
    Type declared = declaredType(annotation);
    if (declared != null) {
      if (declared.isVar()) {
        problems.add(
            problem(
                annotation,
                Severity.ERROR,
                "[GB0204] @GlassBoxFor needs the declared type; write the type instead of var"));
        return null;
      }
      ITypeBinding type = declared.resolveBinding();
      if (type == null
          || !type.isClass() && !type.isInterface() && !type.isEnum() && !type.isRecord()) {
        problems.add(
            problem(
                annotation,
                Severity.ERROR,
                "[GB0204] @GlassBoxFor opens classes; " + declared + " is not a class type"));
        return null;
      }
      return jdk(type.getErasure(), annotation, problems);
    }
    if (values.get("typeName") instanceof String binary && !binary.isBlank()) {
      ITypeBinding found = types.find(binary);
      if (found == null) {
        problems.add(
            problem(
                annotation,
                Severity.ERROR,
                "[GB0204] " + binary + " is not on the test classpath"));
        return null;
      }
      return jdk(found, annotation, problems);
    }
    if (values.get("type") instanceof String name && !name.equals("void")) {
      ITypeBinding found = typeValue(annotation);
      return found == null ? null : jdk(found, annotation, problems);
    }
    problems.add(
        problem(
            annotation,
            Severity.ERROR,
            "[GB0103] @GlassBoxFor on a test class needs type = X.class or typeName = \"...\""));
    return null;
  }

  private static @Nullable ITypeBinding typeValue(Annotation annotation) {
    IAnnotationBinding binding = annotation.resolveAnnotationBinding();
    for (IMemberValuePairBinding pair : binding.getDeclaredMemberValuePairs()) {
      if (pair.getName().equals("type") && pair.getValue() instanceof ITypeBinding type) {
        return type.getErasure();
      }
    }
    return null;
  }

  private static @Nullable ITypeBinding jdk(
      ITypeBinding type, Annotation annotation, List<Problem> problems) {
    String name = type.getQualifiedName();
    if (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk.")) {
      problems.add(
          problem(
              annotation,
              Severity.ERROR,
              "[GB0204] " + name + " is a JDK class; JDK classes cannot be opened"));
      return null;
    }
    return type;
  }

  private static void patterns(
      Annotation annotation,
      GlassBoxForSpec spec,
      ITypeBinding target,
      String attribute,
      List<Pattern> patterns,
      Set<String> own,
      Set<String> inherited,
      List<Problem> problems) {
    for (Pattern pattern : patterns) {
      if (own.stream().anyMatch(name -> pattern.matcher(name).matches())) {
        continue;
      }
      boolean inSuperclass = inherited.stream().anyMatch(name -> pattern.matcher(name).matches());
      if (inSuperclass && spec.inherited()) {
        continue;
      }
      problems.add(
          problem(
              annotation,
              Severity.ERROR,
              inSuperclass
                  ? "[GB0207] "
                      + attribute
                      + " pattern \""
                      + pattern.pattern()
                      + "\" matches only members of a superclass of "
                      + target.getName()
                      + "; add inherited = true"
                  : "[GB0203] "
                      + attribute
                      + " pattern \""
                      + pattern.pattern()
                      + "\" matches nothing in "
                      + target.getName()));
    }
  }

  private static Set<String> fields(ITypeBinding type, boolean inherited) {
    Set<String> names = new LinkedHashSet<>();
    for (ITypeBinding current : hierarchy(type, inherited)) {
      for (IVariableBinding field : current.getDeclaredFields()) {
        names.add(field.getName());
      }
    }
    return names;
  }

  private static Set<String> methods(ITypeBinding type, boolean inherited) {
    Set<String> names = new LinkedHashSet<>();
    for (ITypeBinding current : hierarchy(type, inherited)) {
      for (IMethodBinding method : current.getDeclaredMethods()) {
        if (!method.isConstructor()) {
          names.add(method.getName());
        }
      }
    }
    return names;
  }

  private static Set<String> nestedTypes(ITypeBinding type) {
    Set<String> names = new LinkedHashSet<>();
    for (ITypeBinding nested : type.getDeclaredTypes()) {
      names.add(nested.getName());
    }
    return names;
  }

  /** The type itself, or with {@code inherited} its superclasses and interfaces as well. */
  private static List<ITypeBinding> hierarchy(ITypeBinding type, boolean inherited) {
    List<ITypeBinding> result = new ArrayList<>();
    result.add(type);
    if (!inherited) {
      return result;
    }
    for (int i = 0; i < result.size(); i++) {
      ITypeBinding current = result.get(i);
      if (current.getSuperclass() != null && !result.contains(current.getSuperclass())) {
        result.add(current.getSuperclass().getErasure());
      }
      for (ITypeBinding implemented : current.getInterfaces()) {
        if (!result.contains(implemented.getErasure())) {
          result.add(implemented.getErasure());
        }
      }
    }
    return result;
  }

  // ---------------------------------------------------------------- elements

  private static @Nullable IBinding annotated(Annotation annotation) {
    ASTNode parent = annotation.getParent();
    if (parent instanceof AbstractTypeDeclaration type) {
      return type.resolveBinding();
    }
    if (parent instanceof MethodDeclaration method) {
      return method.resolveBinding();
    }
    if (parent instanceof FieldDeclaration field && !field.fragments().isEmpty()) {
      return ((org.eclipse.jdt.core.dom.VariableDeclarationFragment) field.fragments().get(0))
          .resolveBinding();
    }
    if (parent instanceof org.eclipse.jdt.core.dom.EnumConstantDeclaration constant) {
      return constant.resolveVariable();
    }
    if (parent instanceof SingleVariableDeclaration component
        && component.getParent() instanceof org.eclipse.jdt.core.dom.RecordDeclaration record
        && record.resolveBinding() != null) {
      // A record component: its backing field is what GlassBox opens.
      for (IVariableBinding field : record.resolveBinding().getDeclaredFields()) {
        if (field.getName().equals(component.getName().getIdentifier())) {
          return field;
        }
      }
    }
    return null;
  }

  /** The declared type of the field, parameter or local variable the annotation is on. */
  private static @Nullable Type declaredType(Annotation annotation) {
    ASTNode parent = annotation.getParent();
    if (parent instanceof FieldDeclaration field) {
      return field.getType();
    }
    if (parent instanceof SingleVariableDeclaration variable) {
      return variable.getType();
    }
    if (parent instanceof VariableDeclarationStatement statement) {
      return statement.getType();
    }
    if (parent instanceof VariableDeclarationExpression expression) {
      return expression.getType();
    }
    return null;
  }

  /** The element in the rule engine's terms; {@code null} for anything it does not model. */
  static @Nullable ElementInfo describe(IBinding binding) {
    if (binding instanceof ITypeBinding type) {
      Set<ElementInfo.Flag> flags = flags(type.getModifiers(), type.isSynthetic());
      ElementKind enclosingKind = null;
      if (type.isLocal() || type.isAnonymous()) {
        flags.add(ElementInfo.Flag.LOCAL_OR_ANONYMOUS);
        enclosingKind = ElementKind.CLASS;
      } else if (type.isMember()) {
        enclosingKind = kind(type.getDeclaringClass());
      }
      return new ElementInfo(
          kind(type),
          binaryName(type),
          type.getName(),
          "",
          visibility(type.getModifiers()),
          enclosingKind,
          flags);
    }
    if (binding instanceof IVariableBinding field && field.isField()) {
      ITypeBinding owner = field.getDeclaringClass();
      Set<ElementInfo.Flag> flags = flags(field.getModifiers(), field.isSynthetic());
      if (field.getConstantValue() != null && Modifier.isStatic(field.getModifiers())) {
        flags.add(ElementInfo.Flag.CONSTANT);
      }
      return new ElementInfo(
          ElementKind.FIELD,
          binaryName(owner),
          field.getName(),
          descriptor(field.getType()),
          field.isEnumConstant() ? Visibility.PUBLIC : visibility(field.getModifiers()),
          kind(owner),
          flags);
    }
    if (binding instanceof IMethodBinding method) {
      ITypeBinding owner = method.getDeclaringClass();
      Set<ElementInfo.Flag> flags = flags(method.getModifiers(), method.isSynthetic());
      return new ElementInfo(
          method.isConstructor() ? ElementKind.CONSTRUCTOR : ElementKind.METHOD,
          binaryName(owner),
          method.isConstructor() ? "<init>" : method.getName(),
          descriptor(method),
          owner.isInterface() && !Modifier.isPrivate(method.getModifiers())
              ? Visibility.PUBLIC
              : visibility(method.getModifiers()),
          kind(owner),
          flags);
    }
    return null;
  }

  /** The JVM descriptor of a method, from its erased parameter and return types. */
  private static String descriptor(IMethodBinding method) {
    StringBuilder result = new StringBuilder("(");
    for (ITypeBinding parameter : method.getMethodDeclaration().getParameterTypes()) {
      result.append(descriptor(parameter));
    }
    return result
        .append(')')
        .append(descriptor(method.getMethodDeclaration().getReturnType()))
        .toString();
  }

  /** The JVM descriptor of a type, erased. */
  private static String descriptor(ITypeBinding type) {
    ITypeBinding erased = type.getErasure();
    if (erased.isArray()) {
      return "[" + descriptor(erased.getComponentType());
    }
    if (erased.isPrimitive()) {
      return switch (erased.getName()) {
        case "boolean" -> "Z";
        case "byte" -> "B";
        case "char" -> "C";
        case "short" -> "S";
        case "int" -> "I";
        case "long" -> "J";
        case "float" -> "F";
        case "double" -> "D";
        default -> "V";
      };
    }
    return "L" + binaryName(erased).replace('.', '/') + ";";
  }

  private static ElementKind kind(ITypeBinding type) {
    if (type.isAnnotation()) {
      return ElementKind.ANNOTATION_TYPE;
    }
    if (type.isInterface()) {
      return ElementKind.INTERFACE;
    }
    if (type.isEnum()) {
      return ElementKind.ENUM;
    }
    return type.isRecord() ? ElementKind.RECORD : ElementKind.CLASS;
  }

  private static String binaryName(ITypeBinding type) {
    String binary = type.getErasure().getBinaryName();
    return binary != null ? binary : type.getErasure().getQualifiedName();
  }

  private static Set<ElementInfo.Flag> flags(int modifiers, boolean synthetic) {
    Set<ElementInfo.Flag> flags = EnumSet.noneOf(ElementInfo.Flag.class);
    if (Modifier.isStatic(modifiers)) {
      flags.add(ElementInfo.Flag.STATIC);
    }
    if (Modifier.isFinal(modifiers)) {
      flags.add(ElementInfo.Flag.FINAL);
    }
    if (synthetic) {
      flags.add(ElementInfo.Flag.SYNTHETIC);
    }
    return flags;
  }

  private static Visibility visibility(int modifiers) {
    if (Modifier.isPublic(modifiers)) {
      return Visibility.PUBLIC;
    }
    if (Modifier.isProtected(modifiers)) {
      return Visibility.PROTECTED;
    }
    return Modifier.isPrivate(modifiers) ? Visibility.PRIVATE : Visibility.PACKAGE;
  }

  /** Values as the rule engine expects them; {@code null} if one is not a literal. */
  static @Nullable Map<String, Object> values(IAnnotationBinding binding) {
    Map<String, Object> values = new LinkedHashMap<>();
    for (IMemberValuePairBinding pair : binding.getDeclaredMemberValuePairs()) {
      Object value = convert(pair.getValue());
      if (value == null) {
        return null;
      }
      values.put(pair.getName(), value);
    }
    return values;
  }

  private static @Nullable Object convert(@Nullable Object value) {
    if (value instanceof Object[] array) {
      List<String> items = new ArrayList<>();
      for (Object item : array) {
        if (!(convert(item) instanceof String text)) {
          return null;
        }
        items.add(text);
      }
      return items;
    }
    if (value instanceof String || value instanceof Boolean) {
      return value;
    }
    if (value instanceof Number || value instanceof Character) {
      return value.toString();
    }
    if (value instanceof IVariableBinding constant) {
      return constant.getName();
    }
    if (value instanceof ITypeBinding type) {
      return type.getErasure().getQualifiedName();
    }
    return null;
  }

  private static Problem problem(Annotation annotation, Severity severity, String message) {
    return new Problem(annotation.getStartPosition(), annotation.getLength(), severity, message);
  }
}
