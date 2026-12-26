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

import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.Annotation;
import org.eclipse.jdt.core.dom.BodyDeclaration;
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
import com.macstab.glassbox.rules.GlassBoxAuditSpec;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.TestCodeMessages;
import com.macstab.glassbox.rules.Visibility;

/**
 * The per-annotation checks {@link DeclarationChecks} dispatches to once it has found a
 * {@code @GlassBox} or {@code @GlassBoxFor} annotation: the rule engine's {@link
 * DeclarationValidator} and {@code GB0111} for implicit constructors on {@code @GlassBox}, and the
 * target resolution and pattern checks ({@code GB0203}, {@code GB0204}, {@code GB0205}, {@code
 * GB0207}) on {@code @GlassBoxFor}. Also builds the {@link ElementInfo} the rule engine expects
 * from a JDT binding.
 */
final class AnnotationChecks {

  private AnnotationChecks() {}

  // ---------------------------------------------------------------- @GlassBox

  static void glassBox(
      Annotation annotation,
      IAnnotationBinding binding,
      Policy policy,
      List<DeclarationChecks.Problem> problems) {
    IBinding annotated = annotated(annotation);
    ElementInfo element = annotated == null ? null : describe(annotated);
    Map<String, Object> values = values(binding);
    if (element == null || values == null) {
      return;
    }
    Diagnostics diagnostics = new Diagnostics(policy);
    GlassBoxSpec spec = GlassBoxSpec.parse(values, element, diagnostics);
    boolean openable = DeclarationValidator.validate(element, spec, diagnostics);
    if (DeclarationValidator.unsupportedReason(element).isEmpty()) {
      // The audit sits on the element itself; a type's audit does not cover its members.
      Audit audit = audit(annotation);
      if (audit.readable()) {
        DeclarationValidator.checkAudit(element, audit.spec(), diagnostics);
      }
    }
    if (openable
        && annotated instanceof ITypeBinding type
        && annotation.getParent() instanceof AbstractTypeDeclaration declaration
        && !spec.selects(ElementKind.CONSTRUCTOR)) {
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
          DeclarationChecks.problem(annotation, diagnostic.severity(), diagnostic.format()));
    }
  }

  /**
   * The audit of a declaration: {@code spec} is {@code null} if it has none; an audit whose values
   * cannot be resolved is not {@code readable} and is left alone rather than reported as missing.
   */
  private record Audit(@Nullable GlassBoxAuditSpec spec, boolean readable) {}

  /**
   * The {@code @GlassBoxAudit} on the declaration {@code annotation} is on, read from the source:
   * the annotation has source retention, so only the declaration's own modifiers have it.
   */
  private static Audit audit(Annotation annotation) {
    // Only reached for what annotated() resolves: a body declaration or a record component.
    List<?> modifiers =
        annotation.getParent() instanceof SingleVariableDeclaration component
            ? component.modifiers()
            : ((BodyDeclaration) annotation.getParent()).modifiers();
    for (Object modifier : modifiers) {
      if (modifier instanceof Annotation candidate
          && candidate.resolveAnnotationBinding() instanceof IAnnotationBinding binding
          // Not reached today: JDT gives every annotation a type; kept so an IDE change skips it
          // instead of throwing.
          && binding.getAnnotationType() != null
          && GlassBoxAuditSpec.ANNOTATION_TYPE.equals(
              binding.getAnnotationType().getQualifiedName())) {
        Map<String, Object> raw = new LinkedHashMap<>();
        for (IMemberValuePairBinding pair : binding.getDeclaredMemberValuePairs()) {
          if (pair.getValue() == null) {
            return new Audit(null, false);
          }
          raw.put(pair.getName(), pair.getValue());
        }
        return new Audit(GlassBoxAuditSpec.parse(raw), true);
      }
    }
    return new Audit(null, true);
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

  static void glassBoxFor(
      Annotation annotation,
      IAnnotationBinding binding,
      ReflectionRewriter.Types types,
      Policy policy,
      List<DeclarationChecks.Problem> problems) {
    Map<String, Object> values = values(binding);
    String nonLiteral = nonLiteralAttribute(annotation);
    if (values == null || nonLiteral != null) {
      problems.add(
          DeclarationChecks.problem(
              annotation,
              Severity.ERROR,
              TestCodeMessages.format(
                  RuleId.GB0205,
                  elementName(annotation),
                  TestCodeMessages.literal(nonLiteral == null ? "value" : nonLiteral))));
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
          DeclarationChecks.problem(annotation, diagnostic.severity(), diagnostic.format()));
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
    // Constructors are not inherited.
    patterns(
        annotation,
        spec,
        target,
        "constructors",
        spec.constructors(),
        constructors(target),
        Set.of(),
        problems);
    patterns(
        annotation, spec, target, "types", spec.types(), nestedTypes(target), Set.of(), problems);
  }

  /**
   * The first attribute of {@code @GlassBoxFor} that is not literal syntax, {@code null} if all
   * are; literal syntax, not merely a compile-time-constant value: GB0205 is about what the
   * pre-compile declaration scan can read, so a reference to a {@code static final} field is
   * rejected even though it resolves to a literal value, the same as the javac plugin's {@code
   * TestCodeChecker}.
   */
  private static String nonLiteralAttribute(Annotation annotation) {
    if (annotation instanceof org.eclipse.jdt.core.dom.NormalAnnotation normal) {
      for (Object item : normal.values()) {
        org.eclipse.jdt.core.dom.MemberValuePair pair =
            (org.eclipse.jdt.core.dom.MemberValuePair) item;
        if (!literalSyntax(pair.getName().getIdentifier(), pair.getValue())) {
          return pair.getName().getIdentifier();
        }
      }
      return null;
    }
    if (annotation instanceof org.eclipse.jdt.core.dom.SingleMemberAnnotation single
        && !literalSyntax("value", single.getValue())) {
      return "value";
    }
    return null;
  }

  private static boolean literalSyntax(
      String attribute, org.eclipse.jdt.core.dom.Expression expression) {
    if (expression instanceof org.eclipse.jdt.core.dom.ArrayInitializer array) {
      for (Object item : array.expressions()) {
        if (!literalSyntax(attribute, (org.eclipse.jdt.core.dom.Expression) item)) {
          return false;
        }
      }
      return true;
    }
    if (expression instanceof org.eclipse.jdt.core.dom.BooleanLiteral
        || expression instanceof org.eclipse.jdt.core.dom.StringLiteral
        || expression instanceof org.eclipse.jdt.core.dom.NumberLiteral
        || expression instanceof org.eclipse.jdt.core.dom.CharacterLiteral) {
      return true;
    }
    if (attribute.equals("type") && expression instanceof org.eclipse.jdt.core.dom.TypeLiteral) {
      return true;
    }
    return expression instanceof org.eclipse.jdt.core.dom.Name name
        && name.resolveBinding() instanceof IVariableBinding variable
        && variable.isEnumConstant();
  }

  /**
   * The element of a finding: the annotated variable, else the annotated test class, as the javac
   * plugin names them.
   */
  private static String elementName(Annotation annotation) {
    org.eclipse.jdt.core.dom.ASTNode parent = annotation.getParent();
    List<?> fragments =
        parent instanceof FieldDeclaration field
            ? field.fragments()
            : parent instanceof VariableDeclarationStatement statement
                ? statement.fragments()
                : parent instanceof VariableDeclarationExpression expression
                    ? expression.fragments()
                    : List.of();
    if (!fragments.isEmpty()) {
      return qualified(
          parent,
          ((org.eclipse.jdt.core.dom.VariableDeclarationFragment) fragments.get(0))
              .getName()
              .getIdentifier());
    }
    if (parent instanceof SingleVariableDeclaration variable) {
      return qualified(parent, variable.getName().getIdentifier());
    }
    // The binding is missing only for a duplicate type, whose annotations are skipped earlier; kept
    // so such a type gets the plain annotation name instead of throwing.
    return parent instanceof org.eclipse.jdt.core.dom.AbstractTypeDeclaration declaration
            && declaration.resolveBinding() != null
            && !declaration.resolveBinding().getQualifiedName().isEmpty()
        ? declaration.resolveBinding().getQualifiedName()
        : TestCodeMessages.ANNOTATION;
  }

  /** The variable qualified by its enclosing class, as the javac plugin names it. */
  private static String qualified(org.eclipse.jdt.core.dom.ASTNode node, String variable) {
    for (org.eclipse.jdt.core.dom.ASTNode current = node;
        current != null;
        current = current.getParent()) {
      // The binding is missing only for a duplicate type, whose annotations are skipped earlier;
      // kept so the plain variable name is used instead of throwing.
      if (current instanceof org.eclipse.jdt.core.dom.AbstractTypeDeclaration declaration
          && declaration.resolveBinding() != null
          && !declaration.resolveBinding().getQualifiedName().isEmpty()) {
        return declaration.resolveBinding().getQualifiedName() + "." + variable;
      }
    }
    return variable;
  }

  private static @Nullable ITypeBinding target(
      Annotation annotation,
      Map<String, Object> values,
      ReflectionRewriter.Types types,
      List<DeclarationChecks.Problem> problems) {
    Type declared = declaredType(annotation);
    if (declared != null) {
      if (declared.isVar()) {
        problems.add(
            DeclarationChecks.problem(
                annotation,
                Severity.ERROR,
                TestCodeMessages.format(
                    RuleId.GB0204, elementName(annotation), TestCodeMessages.declaredType())));
        return null;
      }
      ITypeBinding type = declared.resolveBinding();
      if (type == null
          || !type.isClass() && !type.isInterface() && !type.isEnum() && !type.isRecord()) {
        problems.add(
            DeclarationChecks.problem(
                annotation,
                Severity.ERROR,
                TestCodeMessages.format(
                    RuleId.GB0204,
                    elementName(annotation),
                    TestCodeMessages.notAClassType(declared.toString()))));
        return null;
      }
      return jdk(type.getErasure(), annotation, problems);
    }
    if (values.get("typeName") instanceof String binary && !binary.isBlank()) {
      ITypeBinding found = types.find(binary);
      if (found == null) {
        problems.add(
            DeclarationChecks.problem(
                annotation,
                Severity.ERROR,
                TestCodeMessages.format(
                    RuleId.GB0204,
                    elementName(annotation),
                    TestCodeMessages.notOnClasspath(binary))));
        return null;
      }
      return jdk(found, annotation, problems);
    }
    if (values.get("type") instanceof String name && !name.equals("void")) {
      ITypeBinding found = typeValue(annotation);
      return found == null ? null : jdk(found, annotation, problems);
    }
    problems.add(
        DeclarationChecks.problem(
            annotation,
            Severity.ERROR,
            TestCodeMessages.format(
                RuleId.GB0103, elementName(annotation), TestCodeMessages.needsTarget())));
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
      ITypeBinding type, Annotation annotation, List<DeclarationChecks.Problem> problems) {
    String name = type.getQualifiedName();
    if (name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk.")) {
      problems.add(
          DeclarationChecks.problem(
              annotation,
              Severity.ERROR,
              TestCodeMessages.format(
                  RuleId.GB0204, elementName(annotation), TestCodeMessages.jdkClass(name))));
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
      List<DeclarationChecks.Problem> problems) {
    for (Pattern pattern : patterns) {
      if (GlassBoxForSpec.isInvalid(pattern)) {
        continue; // GB0105 already reported it
      }
      if (own.stream().anyMatch(name -> pattern.matcher(name).matches())) {
        continue;
      }
      boolean inSuperclass = inherited.stream().anyMatch(name -> pattern.matcher(name).matches());
      if (inSuperclass && spec.inherited()) {
        continue;
      }
      problems.add(
          DeclarationChecks.problem(
              annotation,
              Severity.ERROR,
              inSuperclass
                  ? TestCodeMessages.format(
                      RuleId.GB0207,
                      elementName(annotation),
                      TestCodeMessages.patternMatchesInheritedOnly(
                          attribute, pattern.pattern(), target.getName(), null))
                  : TestCodeMessages.format(
                      RuleId.GB0203,
                      elementName(annotation),
                      TestCodeMessages.patternMatchesNothing(
                          attribute, pattern.pattern(), target.getName()))));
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

  /**
   * The parameter lists a constructors pattern is matched against, as the build writes them; none
   * for an enum, whose constructors are not selectable.
   */
  private static Set<String> constructors(ITypeBinding type) {
    Set<String> lists = new LinkedHashSet<>();
    if (type.isEnum()) {
      return lists; // the build cannot open an enum constructor
    }
    for (IMethodBinding method : type.getDeclaredMethods()) {
      if (method.isConstructor()) {
        List<String> types = new ArrayList<>();
        for (ITypeBinding parameter : method.getParameterTypes()) {
          types.add(parameter.getErasure().getQualifiedName());
        }
        lists.add("(" + String.join(", ", types) + ")");
      }
    }
    return lists;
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

  /** The declaration an annotation is on, resolved; used for marks and for {@code @GlassBox}. */
  static @Nullable IBinding annotated(Annotation annotation) {
    org.eclipse.jdt.core.dom.ASTNode parent = annotation.getParent();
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
    org.eclipse.jdt.core.dom.ASTNode parent = annotation.getParent();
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
}
