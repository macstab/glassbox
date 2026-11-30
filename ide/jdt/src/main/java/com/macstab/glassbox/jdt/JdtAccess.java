/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.AccessDecider;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.Visibility;

/**
 * The GlassBox decision on the bindings of the Eclipse compiler.
 *
 * <p>Same rules as the javac plugin, with two simplifications of this first version: access kinds
 * ({@code allow}/{@code deny}) are left to the build, and {@code @GlassBoxFor} is read from fields
 * and from the test class, not from parameters or local variables. Test code is recognized by its
 * path: a source root below {@code src/} other than {@code src/main/}.
 *
 * <p>Each allowed access records the accessing type and the declaring type, so the generated code
 * accesses the member directly ({@link JdtHook#nestmate}).
 */
final class JdtAccess {

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  private static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";
  private static final String GLASSBOX_FOR_LIST = "com.macstab.glassbox.api.GlassBoxFor.List";
  private static final int ACC_PUBLIC = 0x0001;
  private static final int ACC_PRIVATE = 0x0002;
  private static final int ACC_PROTECTED = 0x0004;

  private static final Map<PolicyVersion, Policy> POLICIES = new ConcurrentHashMap<>();

  /**
   * Accessing type to the binary names of the declaring types it may access directly. The value
   * holds names, not bindings: a binding reaches its {@code LookupEnvironment}, which reaches every
   * type of the compile, so holding one here would keep the whole weakly-keyed map alive across
   * reconciles instead of letting it shrink with the keys.
   */
  private static final Map<Object, Set<String>> ALLOWED_PAIRS =
      Collections.synchronizedMap(new WeakHashMap<>());

  private JdtAccess() {}

  static boolean allows(Object binding, Object scope) {
    Object unit = field(call(scope, "compilationUnitScope"), "referenceContext");
    String file = fileOf(unit);
    if (file == null || !isTestCode(file)) {
      return false;
    }
    Object accessing = call(scope, "enclosingSourceType");
    if (accessing == null) {
      return false;
    }
    Object owner = isType(binding) ? binding : field(binding, "declaringClass");
    if (owner == null) {
      return false;
    }
    ElementInfo element = describe(binding, owner);
    String testClass = binaryName(outermost(accessing));
    Policy policy = policy(Path.of(file));
    boolean allowed =
        glassBox(binding, owner, element, accessing, testClass, policy)
            || glassBoxFor(binding, owner, accessing, testClass, element, policy);
    if (allowed && !isType(binding)) {
      ALLOWED_PAIRS
          .computeIfAbsent(accessing, k -> ConcurrentHashMap.newKeySet())
          .add(binaryName(owner));
    }
    return allowed;
  }

  /**
   * Tells whether a problem about extending a sealed type is dropped: in test code, for a type
   * opened with {@code @GlassBox(unseal = true)}, which the build's test copy does not seal.
   */
  static boolean dropsSealedProblem(Object sealed, Object reporter) {
    Object result = call(field(reporter, "referenceContext"), "compilationResult");
    String file = string(call(result, "getFileName"));
    if (file == null || !isTestCode(file)) {
      return false;
    }
    Map<String, Object> values = values(annotation(call(sealed, "erasure"), GLASSBOX));
    return values != null && Boolean.TRUE.equals(values.get("unseal"));
  }

  /**
   * After a {@code NullPointerException} in {@code setSuperClass}/{@code setSuperInterfaces}: if a
   * sealed supertype has no scope any more (the ECJ defect), registers the binding as implicitly
   * permitted with the sealed supertypes that still have a scope and no {@code permits} clause, as
   * the original method would, and returns {@code true}; the wrapper then sets the field.
   */
  static boolean completeSuperTypes(Object superTypes, Object binding) {
    Object[] types = superTypes instanceof Object[] array ? array : new Object[] {superTypes};
    boolean defect = false;
    for (Object type : types) {
      Object actual = call(type, "actualType");
      if (actual != null
          && actual.getClass().getSimpleName().equals("SourceTypeBinding")
          && Boolean.TRUE.equals(call(actual, "isSealed"))
          && field(actual, "scope") == null) {
        defect = true;
      }
    }
    if (!defect) {
      return false;
    }
    for (Object type : types) {
      Object actual = call(type, "actualType");
      Object scope = field(actual, "scope");
      if (scope != null
          && Boolean.TRUE.equals(call(actual, "isSealed"))
          && field(field(scope, "referenceContext"), "permittedTypes") == null) {
        invoke(actual, "setImplicitPermittedType", binding);
      }
    }
    return true;
  }

  private static void invoke(@Nullable Object target, String name, Object argument) {
    if (target == null) {
      return;
    }
    for (Class<?> type = target.getClass(); type != null; type = type.getSuperclass()) {
      for (Method method : type.getDeclaredMethods()) {
        if (method.getName().equals(name) && method.getParameterCount() == 1) {
          try {
            method.setAccessible(true);
            method.invoke(target, argument);
          } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("GlassBox: cannot call " + name, e);
          }
          return;
        }
      }
    }
  }

  /**
   * The path of a compilation unit. The search engine (Find References, Call Hierarchy) names its
   * units by the file name alone; the path is in the document of its {@code PossibleMatch}.
   */
  private static @Nullable String fileOf(@Nullable Object unit) {
    String file = unit == null ? null : string(call(unit, "getFileName"));
    if (file != null && !file.contains("/") && !file.contains("\\")) {
      Object source = field(call(unit, "compilationResult"), "compilationUnit");
      String path = string(call(field(source, "document"), "getPath"));
      if (path != null) {
        return path;
      }
    }
    return file;
  }

  static boolean isAllowedPair(Object accessing, Object declaring) {
    Set<String> owners = ALLOWED_PAIRS.get(accessing);
    return owners != null && owners.contains(binaryName(declaring));
  }

  // ---------------------------------------------------------------- @GlassBox

  private static boolean glassBox(
      Object binding,
      Object owner,
      ElementInfo element,
      Object accessing,
      String testClass,
      Policy policy) {
    Map<String, Object> values = values(annotation(binding, GLASSBOX));
    if (values == null && !isType(binding)) {
      Map<String, Object> onType = values(annotation(owner, GLASSBOX));
      String selector =
          element.kind() == ElementKind.FIELD
              ? "fields"
              : element.kind() == ElementKind.CONSTRUCTOR ? "constructors" : "methods";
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
    GlassBoxSpec spec = GlassBoxSpec.parse(values, element, diagnostics);
    return reachable(spec.visibility(), binding, owner, accessing)
        && AccessDecider.checkTestClass(testClass, element, diagnostics)
        && spec.access()
            .allows(
                testClass,
                com.macstab.glassbox.rules.PlaceholderContext.of(element, policy.moduleName()));
  }

  // ------------------------------------------------------------- @GlassBoxFor

  private static boolean glassBoxFor(
      Object binding,
      Object owner,
      Object accessing,
      String testClass,
      ElementInfo element,
      Policy policy) {
    for (Object current = accessing; current != null; current = call(current, "enclosingType")) {
      for (Object declaring = current;
          declaring != null;
          declaring = call(declaring, "superclass")) {
        for (Declaration declaration : declarations(declaring)) {
          GlassBoxForSpec spec =
              GlassBoxForSpec.parse(declaration.values(), "", new Diagnostics(policy));
          if (covers(declaration.type(), spec, binding, owner)
              && reachable(spec.visibility(), binding, owner, accessing)) {
            return AccessDecider.checkTestClass(testClass, element, new Diagnostics(policy));
          }
        }
      }
    }
    return false;
  }

  private record Declaration(String type, Map<String, Object> values) {}

  private static List<Declaration> declarations(Object type) {
    List<Declaration> result = new ArrayList<>();
    for (Object annotation : glassBoxFor(call(type, "getAnnotations"))) {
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
    Object fields = call(type, "fields");
    if (fields instanceof Object[] array) {
      for (Object field : array) {
        for (Object annotation : glassBoxFor(call(field, "getAnnotations"))) {
          Map<String, Object> values = values(annotation);
          Object fieldType = field(field, "type");
          Object erased = fieldType == null ? null : call(fieldType, "erasure");
          if (values != null && erased != null) {
            result.add(new Declaration(string(call(erased, "readableName")), values));
          }
        }
      }
    }
    return result;
  }

  private static List<Object> glassBoxFor(@Nullable Object annotations) {
    List<Object> result = new ArrayList<>();
    if (!(annotations instanceof Object[] array)) {
      return result;
    }
    for (Object annotation : array) {
      String name = annotationName(annotation);
      if (GLASSBOX_FOR.equals(name)) {
        result.add(annotation);
      } else if (GLASSBOX_FOR_LIST.equals(name)) {
        Map<String, Object> raw = rawValues(annotation);
        if (raw.get("value") instanceof Object[] nested) {
          for (Object item : nested) {
            result.add(item);
          }
        } else if (raw.get("value") != null) {
          result.add(raw.get("value"));
        }
      }
    }
    return result;
  }

  /** Mirrors the selection of the build: the type, its members, nested types, superclasses. */
  private static boolean covers(
      String declared, GlassBoxForSpec spec, Object binding, Object owner) {
    String ownerName = string(call(owner, "readableName"));
    if (isType(binding)) {
      String name = string(call(binding, "readableName"));
      if (declared.equals(name) || declared.startsWith(name + ".")) {
        return true;
      }
      Object enclosing = call(binding, "enclosingType");
      return enclosing != null
          && declared.equals(string(call(enclosing, "readableName")))
          && (spec.selectsAll() || matches(spec.types(), string(call(binding, "sourceName"))));
    }
    if (!declared.equals(ownerName) && !spec.inherited()) {
      return false;
    }
    boolean all = spec.selectsAll();
    if (binding.getClass().getSimpleName().contains("FieldBinding")) {
      return all || matches(spec.fields(), string(field(binding, "name")));
    }
    if (Boolean.TRUE.equals(call(binding, "isConstructor"))) {
      return declared.equals(ownerName)
          && (all || matches(spec.constructors(), "(" + parameters(binding) + ")"));
    }
    return all || matches(spec.methods(), string(field(binding, "selector")));
  }

  private static String parameters(Object method) {
    List<String> names = new ArrayList<>();
    if (field(method, "parameters") instanceof Object[] parameters) {
      for (Object parameter : parameters) {
        names.add(string(call(call(parameter, "erasure"), "readableName")));
      }
    }
    return String.join(", ", names);
  }

  private static boolean matches(List<Pattern> patterns, @Nullable String name) {
    return name != null && patterns.stream().anyMatch(p -> p.matcher(name).matches());
  }

  // ------------------------------------------------------------------ shared

  private static boolean reachable(
      Visibility visibility, Object binding, Object owner, Object accessing) {
    Object declaring = isType(binding) ? call(binding, "enclosingType") : owner;
    boolean samePackage =
        packageName(isType(binding) ? binding : owner).equals(packageName(accessing));
    return switch (visibility) {
      case PUBLIC -> true;
      case PACKAGE -> samePackage;
      case PROTECTED -> samePackage || (declaring != null && isSubclass(accessing, declaring));
      case PRIVATE -> false;
    };
  }

  private static boolean isSubclass(Object accessing, Object declaring) {
    String target = string(call(declaring, "readableName"));
    for (Object current = accessing; current != null; current = call(current, "enclosingType")) {
      for (Object type = current; type != null; type = call(type, "superclass")) {
        if (target != null && target.equals(string(call(type, "readableName")))) {
          return true;
        }
      }
    }
    return false;
  }

  private static ElementInfo describe(Object binding, Object owner) {
    String ownerName = binaryName(owner);
    int modifiers = field(binding, "modifiers") instanceof Integer value ? value : 0;
    Visibility visibility =
        (modifiers & ACC_PUBLIC) != 0
            ? Visibility.PUBLIC
            : (modifiers & ACC_PROTECTED) != 0
                ? Visibility.PROTECTED
                : (modifiers & ACC_PRIVATE) != 0 ? Visibility.PRIVATE : Visibility.PACKAGE;
    if (isType(binding)) {
      return new ElementInfo(
          ElementKind.CLASS,
          ownerName,
          string(call(binding, "sourceName")),
          "",
          visibility,
          null,
          Set.of());
    }
    if (binding.getClass().getSimpleName().contains("FieldBinding")) {
      return new ElementInfo(
          ElementKind.FIELD,
          ownerName,
          string(field(binding, "name")),
          "",
          visibility,
          ElementKind.CLASS,
          Set.of());
    }
    boolean constructor = Boolean.TRUE.equals(call(binding, "isConstructor"));
    return new ElementInfo(
        constructor ? ElementKind.CONSTRUCTOR : ElementKind.METHOD,
        ownerName,
        constructor ? "<init>" : string(field(binding, "selector")),
        "",
        visibility,
        ElementKind.CLASS,
        Set.of());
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

  private static boolean isType(Object binding) {
    return binding.getClass().getSimpleName().endsWith("TypeBinding")
        || binding.getClass().getSimpleName().endsWith("ReferenceBinding");
  }

  private static Object outermost(Object type) {
    Object current = type;
    for (Object next = call(current, "enclosingType");
        next != null;
        next = call(next, "enclosingType")) {
      current = next;
    }
    return current;
  }

  private static String binaryName(Object type) {
    String constantPoolName = string(call(type, "constantPoolName"));
    return constantPoolName == null ? "" : constantPoolName.replace('/', '.');
  }

  private static String packageName(Object type) {
    String name = string(call(type, "qualifiedPackageName"));
    return name == null ? "" : name;
  }

  private static @Nullable Object annotation(Object binding, String type) {
    if (call(binding, "getAnnotations") instanceof Object[] annotations) {
      for (Object annotation : annotations) {
        if (type.equals(annotationName(annotation))) {
          return annotation;
        }
      }
    }
    return null;
  }

  private static @Nullable String annotationName(Object annotation) {
    Object type = call(annotation, "getAnnotationType");
    return type == null ? null : string(call(type, "readableName"));
  }

  private static Map<String, Object> rawValues(Object annotation) {
    Map<String, Object> values = new LinkedHashMap<>();
    if (call(annotation, "getElementValuePairs") instanceof Object[] pairs) {
      for (Object pair : pairs) {
        String name = string(call(pair, "getName"));
        Object value = call(pair, "getValue");
        if (name != null && value != null) {
          values.put(name, value);
        }
      }
    }
    return values;
  }

  /** Values as the rule engine expects them; {@code null} if one cannot be read. */
  private static @Nullable Map<String, Object> values(@Nullable Object annotation) {
    if (annotation == null) {
      return null;
    }
    Map<String, Object> values = new LinkedHashMap<>();
    for (Map.Entry<String, Object> entry : rawValues(annotation).entrySet()) {
      Object value = convert(entry.getValue());
      if (value == null) {
        return null;
      }
      values.put(entry.getKey(), value);
    }
    return values;
  }

  private static @Nullable Object convert(Object value) {
    if (value instanceof Object[] array) {
      List<String> items = new ArrayList<>();
      for (Object item : array) {
        Object converted = convert(item);
        if (!(converted instanceof String text)) {
          return null;
        }
        items.add(text);
      }
      return items;
    }
    String type = value.getClass().getSimpleName();
    if (type.equals("BooleanConstant")) {
      return call(value, "booleanValue");
    }
    if (type.endsWith("Constant")) {
      Object text = call(value, "stringValue");
      return text instanceof String ? text : null;
    }
    if (type.contains("FieldBinding")) {
      return string(field(value, "name"));
    }
    if (type.endsWith("TypeBinding") || type.endsWith("ReferenceBinding")) {
      return string(call(call(value, "erasure"), "readableName"));
    }
    return null;
  }

  /** The policy file a directory resolves to, or {@code Optional.empty()}; found once per run. */
  private static final Map<Path, Optional<Path>> POLICY_LOCATIONS = new ConcurrentHashMap<>();

  /** A policy file's content, keyed by its path and last modification, so a rewrite is noticed. */
  private record PolicyVersion(Path file, FileTime lastModified, long size) {}

  private static Policy policy(Path file) {
    Path dir = file.toAbsolutePath().getParent();
    if (dir == null) {
      return Policy.defaults();
    }
    Optional<Path> location = POLICY_LOCATIONS.computeIfAbsent(dir, JdtAccess::locate);
    return location.isEmpty() ? Policy.defaults() : policyAt(location.get());
  }

  private static Optional<Path> locate(Path start) {
    for (Path dir = start; dir != null; dir = dir.getParent()) {
      for (String candidate :
          List.of("build/glassbox/policy.json", "target/glassbox/policy.json")) {
        Path policy = dir.resolve(candidate);
        if (Files.isRegularFile(policy)) {
          return Optional.of(policy);
        }
      }
    }
    return Optional.empty();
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

  /** Methods and fields found by name, per class; {@code canBeSeenBy} probes them repeatedly. */
  private static final Map<String, Optional<Method>> METHODS = new ConcurrentHashMap<>();

  private static final Map<String, Optional<Field>> FIELDS = new ConcurrentHashMap<>();

  private static @Nullable Object call(@Nullable Object target, String name) {
    if (target == null) {
      return null;
    }
    try {
      Method method = findMethod(target.getClass(), name);
      return method == null ? null : method.invoke(target);
    } catch (ReflectiveOperationException e) {
      return null;
    }
  }

  private static @Nullable Object field(@Nullable Object target, String name) {
    if (target == null) {
      return null;
    }
    try {
      Field field = findField(target.getClass(), name);
      return field == null ? null : field.get(target);
    } catch (IllegalAccessException e) {
      return null;
    }
  }

  private static @Nullable Method findMethod(Class<?> type, String name) {
    return METHODS
        .computeIfAbsent(type.getName() + "#" + name, k -> lookupMethod(type, name))
        .orElse(null);
  }

  private static Optional<Method> lookupMethod(Class<?> type, String name) {
    for (Class<?> current = type; current != null; current = current.getSuperclass()) {
      for (Method method : current.getDeclaredMethods()) {
        if (method.getName().equals(name) && method.getParameterCount() == 0) {
          method.setAccessible(true);
          return Optional.of(method);
        }
      }
    }
    return Optional.empty();
  }

  private static @Nullable Field findField(Class<?> type, String name) {
    return FIELDS
        .computeIfAbsent(type.getName() + "#" + name, k -> lookupField(type, name))
        .orElse(null);
  }

  private static Optional<Field> lookupField(Class<?> type, String name) {
    for (Class<?> current = type; current != null; current = current.getSuperclass()) {
      try {
        Field field = current.getDeclaredField(name);
        field.setAccessible(true);
        return Optional.of(field);
      } catch (NoSuchFieldException e) {
        // Try the superclass.
      }
    }
    return Optional.empty();
  }

  private static @Nullable String string(@Nullable Object value) {
    if (value instanceof char[] chars) {
      return new String(chars);
    }
    return value instanceof String text ? text : null;
  }
}
