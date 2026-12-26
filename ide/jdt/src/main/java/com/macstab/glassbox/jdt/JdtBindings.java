/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.agent.Reflection;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.Visibility;

/**
 * Reflective access to the bindings of the Eclipse compiler: ECJ's internal classes are not a
 * stable API, so every read goes through {@link Reflection} instead of a compile-time dependency.
 * {@link JdtAccess} reads this data; it does not read bindings itself.
 */
final class JdtBindings {

  private static final int ACC_PUBLIC = 0x0001;
  private static final int ACC_PRIVATE = 0x0002;
  private static final int ACC_PROTECTED = 0x0004;

  /** The start of a path on a Windows drive. */
  private static final Pattern DRIVE = Pattern.compile("[A-Za-z]:");

  /** {@code LookupEnvironment.getType(char[][])} per class, found once; a miss is cached too. */
  private static final ClassValue<Optional<Method>> GET_TYPE =
      new ClassValue<>() {
        @Override
        protected Optional<Method> computeValue(Class<?> type) {
          for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
              Method method = current.getDeclaredMethod("getType", char[][].class);
              method.setAccessible(true);
              return Optional.of(method);
            } catch (NoSuchMethodException e) {
              // Try the superclass.
            }
          }
          return Optional.empty();
        }
      };

  private JdtBindings() {}

  static @Nullable Object call(@Nullable Object target, String name) {
    return Reflection.call(target, name);
  }

  static @Nullable Object field(@Nullable Object target, String name) {
    return Reflection.field(target, name);
  }

  /** Invokes a one-argument method by name; used only for the ECJ defect workaround. */
  static void invoke(@Nullable Object target, String name, Object argument) {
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

  static boolean isType(Object binding) {
    return binding.getClass().getSimpleName().endsWith("TypeBinding")
        || binding.getClass().getSimpleName().endsWith("ReferenceBinding");
  }

  static String binaryName(Object type) {
    String constantPoolName = string(call(type, "constantPoolName"));
    return constantPoolName == null ? "" : constantPoolName.replace('/', '.');
  }

  static String packageName(Object type) {
    String name = string(call(type, "qualifiedPackageName"));
    return name == null ? "" : name;
  }

  /**
   * The path of a compilation unit. The search engine (Find References, Call Hierarchy) names its
   * units by the file name alone; the path is in the document of its {@code PossibleMatch}.
   */
  static @Nullable String fileOf(@Nullable Object unit) {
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

  /**
   * The file of a compilation unit on the disk. The IDE names a unit by its workspace path ({@code
   * /project/src/test/java/...}), which is no path on the disk, so the policy cannot be found from
   * it; the unit's resource knows the real location. The batch compiler has no resource and names
   * the real path itself, which is the fallback.
   *
   * @param unit what has a {@code compilationResult}: a unit declaration or a reference context
   * @param file the name the compiler gives the unit
   */
  static Path diskPath(@Nullable Object unit, String file) {
    String location = resourceLocation(unit);
    return Path.of(location == null ? file : location);
  }

  /** The location on the disk of a unit's resource, {@code null} without one. */
  private static @Nullable String resourceLocation(@Nullable Object unit) {
    Object source = field(call(unit, "compilationResult"), "compilationUnit");
    Object resource = field(source, "resource");
    if (resource == null) {
      resource = call(source, "getResource");
    }
    String location = string(call(call(resource, "getLocation"), "toOSString"));
    return location == null || location.isEmpty() ? null : location;
  }

  /**
   * The file on the disk a type comes from: the source file of a source type, the class file or the
   * jar of a binary one. The IDE names a source type that is not open in an editor, and a class
   * file of the workspace, by its workspace path, without a resource; it is resolved as the
   * accessing unit's name resolves to that unit's file.
   *
   * @param type a top-level type
   * @param accessingName the name the compiler gives the accessing unit
   * @param accessingFile the accessing unit's file on the disk
   * @return the file, {@code null} if the compiler does not name one
   */
  static @Nullable Path location(Object type, String accessingName, Path accessingFile) {
    String location = resourceLocation(call(field(type, "scope"), "referenceCompilationUnit"));
    if (location != null) {
      return Path.of(location);
    }
    String name = string(call(type, "getFileName"));
    if (name == null) {
      return null;
    }
    // A class in a jar: "lib.jar|com/acme/Calc.class".
    int entry = name.indexOf('|');
    String path = entry < 0 ? name : jarPath(name.substring(0, entry));
    Path file = Path.of(path);
    // A drive is the disk's: a workspace path starts with a separator.
    return Files.exists(file) || DRIVE.matcher(path).lookingAt()
        ? file
        : rebased(path, accessingName, accessingFile);
  }

  /**
   * The jar of a class file the IDE names. The IDE puts the memento of the jar's package fragment
   * root before the entry: {@code =project/path}, the path escaped by a backslash before each of
   * its special characters, a path of the project relative to it, then, for a jar with attributes
   * or in a runtime image, more behind {@code =} or {@code `}. Any other name is the jar's path.
   *
   * @param jar the part of the name before the entry
   * @return the path of the jar: on the disk, or in the workspace, which is told by the caller
   */
  private static String jarPath(String jar) {
    if (!jar.startsWith("=")) {
      return jar;
    }
    StringBuilder project = new StringBuilder();
    StringBuilder path = new StringBuilder();
    StringBuilder current = project;
    for (int i = 1; i < jar.length(); i++) {
      char c = jar.charAt(i);
      if (c == '\\') {
        current.append(jar.charAt(++i));
      } else if (c == '/') {
        current = path;
      } else if (current == path && (c == '=' || c == '`')) {
        break;
      } else {
        current.append(c);
      }
    }
    boolean absolute = path.charAt(0) == '/' || DRIVE.matcher(path).lookingAt();
    return absolute ? path.toString() : "/" + project + "/" + path;
  }

  /**
   * A workspace path on the disk: the accessing unit's name and file end alike, and what differs
   * before that, the workspace's prefix and the disk's, is swapped. A name that does not start with
   * the workspace's prefix stays as it is.
   */
  static Path rebased(String name, String accessingName, Path accessingFile) {
    // Workspace paths have "/" on Windows too.
    String disk = accessingFile.toString().replace('\\', '/');
    int common = 0;
    while (common < accessingName.length()
        && common < disk.length()
        && accessingName.charAt(accessingName.length() - 1 - common)
            == disk.charAt(disk.length() - 1 - common)) {
      common++;
    }
    String prefix = accessingName.substring(0, accessingName.length() - common);
    return name.startsWith(prefix)
        ? Path.of(disk.substring(0, disk.length() - common) + name.substring(prefix.length()))
        : Path.of(name);
  }

  /**
   * Whether the {@code LookupEnvironment} behind a scope resolves a type, which is whether the
   * scope's project has it on its classpath or in its sources. A {@code MissingTypeBinding} does
   * not count: the compiler creates one for an annotation type that a class file mentions but the
   * classpath lacks.
   */
  static boolean resolves(@Nullable Object scope, String name) {
    Object environment = call(scope, "environment");
    return environment != null && topLevel(environment, name.split("\\.")) != null;
  }

  /**
   * The type a qualified name denotes in the {@code LookupEnvironment} behind a scope, nested types
   * separated by dots: the environment finds top-level types only, the member types are looked up
   * in the type found.
   *
   * @return the binding, {@code null} if the name does not resolve
   */
  static @Nullable Object type(@Nullable Object scope, String name) {
    Object environment = call(scope, "environment");
    if (environment == null) {
      return null;
    }
    String[] parts = name.split("\\.");
    for (int length = parts.length; length > 0; length--) {
      Object type = topLevel(environment, Arrays.copyOf(parts, length));
      for (int i = length; type != null && i < parts.length; i++) {
        type = memberType(type, parts[i]);
      }
      if (type != null) {
        return type;
      }
    }
    return null;
  }

  private static @Nullable Object memberType(Object type, String simpleName) {
    for (Object member : (Object[]) call(type, "memberTypes")) {
      if (simpleName.equals(string(call(member, "sourceName")))) {
        return member;
      }
    }
    return null;
  }

  private static @Nullable Object topLevel(Object environment, String[] names) {
    char[][] compoundName = Arrays.stream(names).map(String::toCharArray).toArray(char[][]::new);
    Method method = GET_TYPE.get(environment.getClass()).orElse(null);
    try {
      Object type = method == null ? null : method.invoke(environment, (Object) compoundName);
      return type != null
              && Boolean.TRUE.equals(call(type, "isValidBinding"))
              && !Boolean.TRUE.equals(call(type, "isMissingType"))
          ? type
          : null;
    } catch (ReflectiveOperationException | RuntimeException e) {
      return null;
    }
  }

  static ElementInfo describe(Object binding, Object owner) {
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

  static String parameters(Object method) {
    List<String> names = new ArrayList<>();
    if (field(method, "parameters") instanceof Object[] parameters) {
      for (Object parameter : parameters) {
        names.add(erasedName(parameter));
      }
    }
    return String.join(", ", names);
  }

  static @Nullable Object annotation(Object binding, String type) {
    if (call(binding, "getAnnotations") instanceof Object[] annotations) {
      for (Object annotation : annotations) {
        if (type.equals(annotationName(annotation))) {
          return annotation;
        }
      }
    }
    return null;
  }

  static @Nullable String annotationName(Object annotation) {
    Object type = call(annotation, "getAnnotationType");
    return type == null ? null : string(call(type, "readableName"));
  }

  static Map<String, Object> rawValues(Object annotation) {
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
  static @Nullable Map<String, Object> values(@Nullable Object annotation) {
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
      return erasedName(value);
    }
    return null;
  }

  /**
   * The name the build selects by, as javac's qualified name: {@code Box<String>} and the generic
   * {@code Box<T>} are both {@code Box}. ECJ's {@code readableName} of an erasure still appends the
   * type variables of a generic type, also inside a member or array type ({@code Box<T>.Key}).
   */
  static @Nullable String erasedName(Object type) {
    String readable = string(call(call(type, "erasure"), "readableName"));
    if (readable == null) {
      return null;
    }
    StringBuilder name = new StringBuilder(readable.length());
    int depth = 0;
    for (char c : readable.toCharArray()) {
      if (c == '<') {
        depth++;
      } else if (c == '>') {
        depth--;
      } else if (depth == 0) {
        name.append(c);
      }
    }
    return name.toString();
  }

  static @Nullable String string(@Nullable Object value) {
    if (value instanceof char[] chars) {
      return new String(chars);
    }
    return value instanceof String text ? text : null;
  }
}
