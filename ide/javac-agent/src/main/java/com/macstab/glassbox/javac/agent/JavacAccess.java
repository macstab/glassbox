/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.tools.JavaFileObject;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.AccessDecider;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.PlaceholderContext;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.Visibility;

/**
 * The GlassBox decision on the symbols of javac, through {@code javax.lang.model}: javac's symbols
 * are its elements. Only the environment of the access (file and accessing class) is read by
 * reflection.
 *
 * <p>Same rules as the agent of the Eclipse compiler: access kinds ({@code allow}/{@code deny}) are
 * left to the build, and {@code @GlassBoxFor} is read from fields and from the test class. Test
 * code is recognized by its path: a source root below {@code src/} other than {@code src/main/}.
 */
final class JavacAccess {

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  private static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";
  private static final String GLASSBOX_FOR_LIST = "com.macstab.glassbox.api.GlassBoxFor.List";

  private static final Map<PolicyVersion, Policy> POLICIES = new ConcurrentHashMap<>();

  private JavacAccess() {}

  static boolean allows(Object symbol, Object env) {
    if (!(symbol instanceof Element element)) {
      return false;
    }
    String file = file(env);
    if (file == null || !isTestCode(file)) {
      return false;
    }
    if (!(field(field(env, "enclClass"), "sym") instanceof TypeElement accessing)) {
      return false;
    }
    TypeElement owner = element instanceof TypeElement type ? type : enclosingType(element);
    if (owner == null) {
      return false;
    }
    ElementInfo info = describe(element, owner);
    if (info == null) {
      return false;
    }
    String testClass = binaryName(outermost(accessing));
    Policy policy = policy(Path.of(file));
    return glassBox(element, owner, info, accessing, testClass, policy)
        || glassBoxFor(element, owner, accessing, testClass, info, policy);
  }

  // ------------------------------------------------------------------ unseal

  private static final Set<String> SEALED_ERRORS =
      Set.of(
          "compiler.err.cant.inherit.from.sealed",
          "compiler.err.local.classes.cant.extend.sealed",
          "compiler.err.non.sealed.sealed.or.final.expected",
          "compiler.err.non.sealed.or.sealed.expected");

  /**
   * Tells whether a diagnostic is an error that forbids test code to extend a sealed type the build
   * unseals for tests ({@code @GlassBox(unseal = true)}).
   */
  static boolean dropsDiagnostic(Object diagnostic) {
    if (!(diagnostic instanceof javax.tools.Diagnostic<?> report)
        || !SEALED_ERRORS.contains(report.getCode())
        || !(report.getSource() instanceof JavaFileObject source)) {
      return false;
    }
    URI uri = source.toUri();
    String file = "file".equals(uri.getScheme()) ? Path.of(uri).toString() : source.getName();
    if (!isTestCode(file)) {
      return false;
    }
    if (call(diagnostic, "getArgs") instanceof Object[] args
        && args.length > 0
        && args[0] instanceof TypeElement sealed) {
      return unsealed(sealed);
    }
    // Local and anonymous classes: the diagnostic points at the class.
    Object position = call(diagnostic, "getDiagnosticPosition");
    Object tree = call(position, "getTree");
    Object type = field(tree, "sym");
    if (type == null) {
      type = field(field(tree, "def"), "sym");
    }
    if (!(type instanceof TypeElement local)) {
      return false;
    }
    TypeElement superclass = superclass(local);
    if (superclass != null && unsealed(superclass)) {
      return true;
    }
    for (TypeMirror implemented : local.getInterfaces()) {
      if (implemented instanceof DeclaredType declared
          && declared.asElement() instanceof TypeElement element
          && unsealed(element)) {
        return true;
      }
    }
    return false;
  }

  private static boolean unsealed(TypeElement type) {
    Map<String, Object> values = values(annotation(type, GLASSBOX));
    return values != null && Boolean.TRUE.equals(values.get("unseal"));
  }

  // ---------------------------------------------------------------- @GlassBox

  private static boolean glassBox(
      Element element,
      TypeElement owner,
      ElementInfo info,
      TypeElement accessing,
      String testClass,
      Policy policy) {
    Map<String, Object> values = values(annotation(element, GLASSBOX));
    if (values == null && !(element instanceof TypeElement)) {
      Map<String, Object> onType = values(annotation(owner, GLASSBOX));
      String selector =
          info.kind() == ElementKind.FIELD
              ? "fields"
              : info.kind() == ElementKind.CONSTRUCTOR ? "constructors" : "methods";
      if (onType != null
          && (Boolean.TRUE.equals(onType.get("all"))
              || Boolean.TRUE.equals(onType.get(selector)))) {
        values = onType;
      }
    }
    if (values == null) {
      return false;
    }
    Diagnostics diagnostics = new Diagnostics(policy);
    GlassBoxSpec spec = GlassBoxSpec.parse(values, info, diagnostics);
    return reachable(spec.visibility(), element, owner, accessing)
        && AccessDecider.checkTestClass(testClass, info, diagnostics)
        && spec.access().allows(testClass, PlaceholderContext.of(info, policy.moduleName()));
  }

  // ------------------------------------------------------------- @GlassBoxFor

  private static boolean glassBoxFor(
      Element element,
      TypeElement owner,
      TypeElement accessing,
      String testClass,
      ElementInfo info,
      Policy policy) {
    for (TypeElement current = accessing; current != null; current = enclosingType(current)) {
      for (TypeElement declaring = current; declaring != null; declaring = superclass(declaring)) {
        for (Declaration declaration : declarations(declaring)) {
          GlassBoxForSpec spec =
              GlassBoxForSpec.parse(declaration.values(), "", new Diagnostics(policy));
          if (covers(declaration.type(), spec, element, owner)
              && reachable(spec.visibility(), element, owner, accessing)) {
            return AccessDecider.checkTestClass(testClass, info, new Diagnostics(policy));
          }
        }
      }
    }
    return false;
  }

  private record Declaration(String type, Map<String, Object> values) {}

  private static List<Declaration> declarations(TypeElement type) {
    List<Declaration> result = new ArrayList<>();
    for (AnnotationMirror annotation : glassBoxFor(type)) {
      Map<String, Object> values = values(annotation);
      if (values == null) {
        continue;
      }
      String target = null;
      if (values.get("typeName") instanceof String binary && !binary.isBlank()) {
        target = binary.replace('$', '.');
      } else if (values.get("type") instanceof String name && !name.equals("void")) {
        target = name;
      }
      if (target != null) {
        result.add(new Declaration(target, values));
      }
    }
    for (Element member : type.getEnclosedElements()) {
      if (member.getKind() != javax.lang.model.element.ElementKind.FIELD) {
        continue;
      }
      for (AnnotationMirror annotation : glassBoxFor(member)) {
        Map<String, Object> values = values(annotation);
        String fieldType = typeName(member.asType());
        if (values != null && fieldType != null) {
          result.add(new Declaration(fieldType, values));
        }
      }
    }
    return result;
  }

  private static List<AnnotationMirror> glassBoxFor(Element element) {
    List<AnnotationMirror> result = new ArrayList<>();
    for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
      String name = annotationName(annotation);
      if (GLASSBOX_FOR.equals(name)) {
        result.add(annotation);
      } else if (GLASSBOX_FOR_LIST.equals(name)) {
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
            annotation.getElementValues().entrySet()) {
          if (entry.getKey().getSimpleName().contentEquals("value")
              && entry.getValue().getValue() instanceof List<?> nested) {
            for (Object item : nested) {
              if (item instanceof AnnotationValue value
                  && value.getValue() instanceof AnnotationMirror mirror) {
                result.add(mirror);
              }
            }
          }
        }
      }
    }
    return result;
  }

  /** Mirrors the selection of the build: the type, its members, nested types, superclasses. */
  private static boolean covers(
      String declared, GlassBoxForSpec spec, Element element, TypeElement owner) {
    String ownerName = owner.getQualifiedName().toString();
    if (element instanceof TypeElement type) {
      String name = type.getQualifiedName().toString();
      if (declared.equals(name) || declared.startsWith(name + ".")) {
        return true;
      }
      TypeElement enclosing = enclosingType(type);
      return enclosing != null
          && declared.equals(enclosing.getQualifiedName().toString())
          && (spec.selectsAll() || matches(spec.types(), type.getSimpleName().toString()));
    }
    if (!declared.equals(ownerName) && !spec.inherited()) {
      return false;
    }
    boolean all = spec.selectsAll();
    String name = element.getSimpleName().toString();
    return switch (element.getKind()) {
      case FIELD, ENUM_CONSTANT -> all || matches(spec.fields(), name);
      case CONSTRUCTOR ->
          declared.equals(ownerName)
              && (all
                  || matches(
                      spec.constructors(), "(" + parameters((ExecutableElement) element) + ")"));
      case METHOD -> all || matches(spec.methods(), name);
      default -> false;
    };
  }

  private static String parameters(ExecutableElement method) {
    List<String> names = new ArrayList<>();
    for (VariableElement parameter : method.getParameters()) {
      String name = typeName(parameter.asType());
      names.add(name == null ? parameter.asType().toString() : name);
    }
    return String.join(", ", names);
  }

  private static boolean matches(List<Pattern> patterns, @Nullable String name) {
    return name != null && patterns.stream().anyMatch(p -> p.matcher(name).matches());
  }

  // ------------------------------------------------------------------ shared

  private static boolean reachable(
      Visibility visibility, Element element, TypeElement owner, TypeElement accessing) {
    TypeElement declaring = element instanceof TypeElement type ? enclosingType(type) : owner;
    boolean samePackage = packageName(owner).equals(packageName(accessing));
    return switch (visibility) {
      case PUBLIC -> true;
      case PACKAGE -> samePackage;
      case PROTECTED -> samePackage || (declaring != null && isSubclass(accessing, declaring));
      case PRIVATE -> false;
    };
  }

  private static boolean isSubclass(TypeElement accessing, TypeElement declaring) {
    String target = declaring.getQualifiedName().toString();
    for (TypeElement current = accessing; current != null; current = enclosingType(current)) {
      for (TypeElement type = current; type != null; type = superclass(type)) {
        if (target.equals(type.getQualifiedName().toString())) {
          return true;
        }
      }
    }
    return false;
  }

  private static @Nullable ElementInfo describe(Element element, TypeElement owner) {
    Visibility visibility = visibility(element.getModifiers());
    String ownerName = binaryName(owner);
    return switch (element.getKind()) {
      case CLASS, INTERFACE, ENUM, RECORD, ANNOTATION_TYPE ->
          new ElementInfo(
              ElementKind.CLASS,
              ownerName,
              element.getSimpleName().toString(),
              "",
              visibility,
              null,
              Set.of());
      case FIELD, ENUM_CONSTANT ->
          new ElementInfo(
              ElementKind.FIELD,
              ownerName,
              element.getSimpleName().toString(),
              "",
              visibility,
              ElementKind.CLASS,
              Set.of());
      case METHOD ->
          new ElementInfo(
              ElementKind.METHOD,
              ownerName,
              element.getSimpleName().toString(),
              "",
              visibility,
              ElementKind.CLASS,
              Set.of());
      case CONSTRUCTOR ->
          new ElementInfo(
              ElementKind.CONSTRUCTOR,
              ownerName,
              "<init>",
              "",
              visibility,
              ElementKind.CLASS,
              Set.of());
      default -> null;
    };
  }

  private static Visibility visibility(Set<Modifier> modifiers) {
    if (modifiers.contains(Modifier.PUBLIC)) {
      return Visibility.PUBLIC;
    }
    if (modifiers.contains(Modifier.PROTECTED)) {
      return Visibility.PROTECTED;
    }
    return modifiers.contains(Modifier.PRIVATE) ? Visibility.PRIVATE : Visibility.PACKAGE;
  }

  /** The Gradle/Maven source-set layout: {@code .../src/<set>/(java|kotlin|groovy|scala)/...}. */
  private static final Pattern SOURCE_SET =
      Pattern.compile("(?:^|/)src/([^/]+)/(?:java|kotlin|groovy|scala)/");

  static boolean isTestCode(String file) {
    String path = file.replace('\\', '/');
    String set = null;
    Matcher matcher = SOURCE_SET.matcher(path);
    while (matcher.find()) {
      set = matcher.group(1);
    }
    return set != null && !set.equals("main");
  }

  private static @Nullable String file(Object env) {
    if (!(field(field(env, "toplevel"), "sourcefile") instanceof JavaFileObject source)) {
      return null;
    }
    URI uri = source.toUri();
    if ("file".equals(uri.getScheme())) {
      return Path.of(uri).toString();
    }
    return uri.getPath() != null ? uri.getPath() : source.getName();
  }

  // ---------------------------------------------------------------- elements

  private static @Nullable TypeElement enclosingType(Element element) {
    for (Element current = element.getEnclosingElement();
        current != null;
        current = current.getEnclosingElement()) {
      if (current instanceof TypeElement type) {
        return type;
      }
      if (current instanceof PackageElement) {
        return null;
      }
    }
    return null;
  }

  private static TypeElement outermost(TypeElement type) {
    TypeElement current = type;
    for (TypeElement enclosing = enclosingType(current);
        enclosing != null;
        enclosing = enclosingType(current)) {
      current = enclosing;
    }
    return current;
  }

  private static @Nullable TypeElement superclass(TypeElement type) {
    TypeMirror superclass = type.getSuperclass();
    return superclass instanceof DeclaredType declared
            && declared.asElement() instanceof TypeElement element
        ? element
        : null;
  }

  /** The binary name: javac's flat name, computed from the nesting if it cannot be read. */
  static String binaryName(TypeElement type) {
    Object flat = call(type, "flatName");
    if (flat != null) {
      return flat.toString();
    }
    TypeElement enclosing = enclosingType(type);
    if (enclosing != null) {
      return binaryName(enclosing) + "$" + type.getSimpleName();
    }
    return type.getQualifiedName().toString();
  }

  private static String packageName(TypeElement type) {
    for (Element current = type; current != null; current = current.getEnclosingElement()) {
      if (current instanceof PackageElement pkg) {
        return pkg.getQualifiedName().toString();
      }
    }
    return "";
  }

  private static @Nullable String typeName(TypeMirror type) {
    if (type instanceof DeclaredType declared
        && declared.asElement() instanceof TypeElement element) {
      return element.getQualifiedName().toString();
    }
    if (type.getKind().isPrimitive() || type.getKind() == TypeKind.VOID) {
      return type.toString();
    }
    return null;
  }

  // ------------------------------------------------------------- annotations

  private static @Nullable AnnotationMirror annotation(Element element, String type) {
    for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
      if (type.equals(annotationName(annotation))) {
        return annotation;
      }
    }
    return null;
  }

  private static @Nullable String annotationName(AnnotationMirror annotation) {
    Element type = annotation.getAnnotationType().asElement();
    return type instanceof TypeElement element ? element.getQualifiedName().toString() : null;
  }

  /** Values as the rule engine expects them; {@code null} if one cannot be read. */
  static @Nullable Map<String, Object> values(@Nullable AnnotationMirror annotation) {
    if (annotation == null) {
      return null;
    }
    Map<String, Object> values = new LinkedHashMap<>();
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        annotation.getElementValues().entrySet()) {
      Object value = convert(entry.getValue().getValue());
      if (value == null) {
        return null;
      }
      values.put(entry.getKey().getSimpleName().toString(), value);
    }
    return values;
  }

  private static @Nullable Object convert(@Nullable Object value) {
    if (value instanceof List<?> list) {
      List<String> items = new ArrayList<>();
      for (Object item : list) {
        Object converted =
            item instanceof AnnotationValue nested ? convert(nested.getValue()) : null;
        if (!(converted instanceof String text)) {
          return null;
        }
        items.add(text);
      }
      return items;
    }
    if (value instanceof Boolean || value instanceof String) {
      return value;
    }
    if (value instanceof Number || value instanceof Character) {
      return value.toString();
    }
    if (value instanceof VariableElement constant) {
      return constant.getSimpleName().toString();
    }
    if (value instanceof TypeMirror type) {
      return typeName(type);
    }
    return null;
  }

  // ---------------------------------------------------------------- policy

  /** A policy file's content, keyed by its path and last modification, so a rewrite is noticed. */
  private record PolicyVersion(Path file, FileTime lastModified, long size) {}

  private static Policy policy(Path file) {
    for (Path dir = file.toAbsolutePath().getParent(); dir != null; dir = dir.getParent()) {
      for (String candidate :
          List.of("build/glassbox/policy.json", "target/glassbox/policy.json")) {
        Path policy = dir.resolve(candidate);
        if (Files.isRegularFile(policy)) {
          return policyAt(policy);
        }
      }
    }
    return Policy.defaults();
  }

  private static Policy policyAt(Path file) {
    PolicyVersion version;
    try {
      BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
      version = new PolicyVersion(file, attributes.lastModifiedTime(), attributes.size());
    } catch (IOException e) {
      return Policy.defaults();
    }
    Policy cached = POLICIES.get(version);
    if (cached != null) {
      return cached;
    }
    Policy policy = read(file);
    if (policy == null) {
      // A transient read failure is not cached: the next access tries again.
      return Policy.defaults();
    }
    POLICIES.put(version, policy);
    return policy;
  }

  private static @Nullable Policy read(Path file) {
    try {
      return PolicyJson.read(Files.readString(file, StandardCharsets.UTF_8));
    } catch (IOException | IllegalArgumentException e) {
      return null;
    }
  }

  // -------------------------------------------------------------- reflection

  private static @Nullable Object call(@Nullable Object target, String name) {
    if (target == null) {
      return null;
    }
    try {
      for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
        for (Method method : type.getDeclaredMethods()) {
          if (method.getName().equals(name) && method.getParameterCount() == 0) {
            method.setAccessible(true);
            return method.invoke(target);
          }
        }
      }
      return null;
    } catch (ReflectiveOperationException | RuntimeException e) {
      return null;
    }
  }

  private static @Nullable Object field(@Nullable Object target, String name) {
    if (target == null) {
      return null;
    }
    for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
      try {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
      } catch (NoSuchFieldException e) {
        // Try the superclass.
      } catch (IllegalAccessException | RuntimeException e) {
        return null;
      }
    }
    return null;
  }
}
