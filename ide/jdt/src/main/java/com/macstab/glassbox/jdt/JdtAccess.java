/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.agent.AccessShape;
import com.macstab.glassbox.agent.Modules;
import com.macstab.glassbox.rules.AccessDecider;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.PlaceholderContext;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.TestSources;
import com.macstab.glassbox.rules.Visibility;

/**
 * The GlassBox decision on the bindings of the Eclipse compiler.
 *
 * <p>Same rules as the javac plugin, with two simplifications of this first version: access kinds
 * ({@code allow}/{@code deny}) are left to the build, and {@code @GlassBoxFor} is read from fields
 * and from the test class, not from parameters or local variables. {@link JdtBindings} reads the
 * bindings; this class only decides.
 *
 * <p>Each allowed access records the accessing type and the declaring type, so the generated code
 * accesses the member directly ({@link JdtHook#nestmate}).
 */
final class JdtAccess {

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  private static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";
  private static final String GLASSBOX_FOR_LIST = "com.macstab.glassbox.api.GlassBoxFor.List";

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
    Object unit =
        JdtBindings.field(JdtBindings.call(scope, "compilationUnitScope"), "referenceContext");
    String name = JdtBindings.fileOf(unit);
    if (name == null) {
      return false;
    }
    Path file = JdtBindings.diskPath(unit, name);
    Policy policy = PolicyFiles.near(file);
    if (!TestSources.isTest(file.toString(), policy.testSourceRoots())
        || !usesGlassBox(scope, file)) {
      return false;
    }
    Object accessing = JdtBindings.call(scope, "enclosingSourceType");
    if (accessing == null) {
      return false;
    }
    Object owner =
        JdtBindings.isType(binding) ? binding : JdtBindings.field(binding, "declaringClass");
    if (owner == null) {
      return false;
    }
    ElementInfo element = JdtBindings.describe(binding, owner);
    String testClass = JdtBindings.binaryName(outermost(accessing));
    boolean allowed =
        (glassBox(binding, owner, element, accessing, testClass, policy)
                && declaredInModule(owner, name, file))
            || glassBoxFor(binding, owner, accessing, testClass, element, policy, name, file);
    if (allowed && !JdtBindings.isType(binding)) {
      ALLOWED_PAIRS
          .computeIfAbsent(accessing, k -> ConcurrentHashMap.newKeySet())
          .add(JdtBindings.binaryName(owner));
    }
    return allowed;
  }

  /**
   * Tells whether the project of an accessing file uses GlassBox, as the build does: only a module
   * with the plugin gets the test copy that opens members, and the plugin writes its {@code
   * policy.json}. Before the first build there is none, so the annotation resolving in the
   * accessing compilation decides.
   */
  static boolean usesGlassBox(Object scope, Path file) {
    return PolicyFiles.exists(file)
        || JdtBindings.resolves(scope, GLASSBOX)
        || JdtBindings.resolves(scope, GLASSBOX_FOR);
  }

  /**
   * Tells whether a problem about extending a sealed type is dropped: in test code, for a type
   * opened with {@code @GlassBox(unseal = true)}, which the build's test copy does not seal, in a
   * project that uses GlassBox.
   */
  static boolean dropsSealedProblem(Object sealed, Object reporter) {
    Object context = JdtBindings.field(reporter, "referenceContext");
    Object result = JdtBindings.call(context, "compilationResult");
    String name = JdtBindings.string(JdtBindings.call(result, "getFileName"));
    if (name == null) {
      return false;
    }
    Path file = JdtBindings.diskPath(context, name);
    Policy policy = PolicyFiles.near(file);
    if (!TestSources.isTest(file.toString(), policy.testSourceRoots())
        || !usesGlassBox(JdtBindings.field(context, "scope"), file)) {
      return false;
    }
    Map<String, Object> values =
        JdtBindings.values(JdtBindings.annotation(JdtBindings.call(sealed, "erasure"), GLASSBOX));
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
      Object actual = JdtBindings.call(type, "actualType");
      if (actual != null
          && isSourceType(actual)
          && Boolean.TRUE.equals(JdtBindings.call(actual, "isSealed"))
          && JdtBindings.field(actual, "scope") == null) {
        defect = true;
      }
    }
    if (!defect) {
      return false;
    }
    for (Object type : types) {
      Object actual = JdtBindings.call(type, "actualType");
      Object scope = JdtBindings.field(actual, "scope");
      if (scope != null
          && Boolean.TRUE.equals(JdtBindings.call(actual, "isSealed"))
          && JdtBindings.field(JdtBindings.field(scope, "referenceContext"), "permittedTypes")
              == null) {
        JdtBindings.invoke(actual, "setImplicitPermittedType", binding);
      }
    }
    return true;
  }

  /** A top-level, member or local type of the sources: {@code SourceTypeBinding} or a subclass. */
  private static boolean isSourceType(Object type) {
    for (Class<?> c = type.getClass(); c != null; c = c.getSuperclass()) {
      if (c.getSimpleName().equals("SourceTypeBinding")) {
        return true;
      }
    }
    return false;
  }

  static boolean isAllowedPair(Object accessing, Object declaring) {
    Set<String> owners = ALLOWED_PAIRS.get(accessing);
    return owners != null && owners.contains(JdtBindings.binaryName(declaring));
  }

  // ---------------------------------------------------------------- @GlassBox

  private static boolean glassBox(
      Object binding,
      Object owner,
      ElementInfo element,
      Object accessing,
      String testClass,
      Policy policy) {
    Map<String, Object> values = JdtBindings.values(JdtBindings.annotation(binding, GLASSBOX));
    if (values == null) {
      // A member is selected by its owner's annotation, a nested type by its enclosing type's.
      Object declaring =
          JdtBindings.isType(binding) ? JdtBindings.call(binding, "enclosingType") : owner;
      Map<String, Object> onType =
          declaring == null
              ? null
              : JdtBindings.values(JdtBindings.annotation(declaring, GLASSBOX));
      String selector =
          switch (element.kind()) {
            case FIELD -> "fields";
            case CONSTRUCTOR -> "constructors";
            case CLASS -> "types";
            default -> "methods";
          };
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
        && spec.access().allows(testClass, PlaceholderContext.of(element, policy.moduleName()));
  }

  /**
   * Tells whether the accessing file's module declares the owner: the build opens a member that
   * GlassBox annotates only for the tests of that module; the tests of every other module need a
   * declaration with GlassBoxFor.
   */
  private static boolean declaredInModule(Object owner, String name, Path file) {
    Object type = outermost(owner);
    return Modules.declares(
        file, JdtBindings.location(type, name, file), JdtBindings.binaryName(type));
  }

  // ------------------------------------------------------------- @GlassBoxFor

  private static boolean glassBoxFor(
      Object binding,
      Object owner,
      Object accessing,
      String testClass,
      ElementInfo element,
      Policy policy,
      String accessingName,
      Path accessingFile) {
    for (Object current = accessing;
        current != null;
        current = JdtBindings.call(current, "enclosingType")) {
      for (Object declaring = current;
          declaring != null;
          declaring = JdtBindings.call(declaring, "superclass")) {
        for (Declaration declaration : declarations(declaring)) {
          GlassBoxForSpec spec =
              GlassBoxForSpec.parse(declaration.values(), "", new Diagnostics(policy));
          if (covers(
                  declaration.type(), spec, binding, owner, accessing, accessingName, accessingFile)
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
    for (Object annotation : glassBoxFor(JdtBindings.call(type, "getAnnotations"))) {
      Map<String, Object> values = JdtBindings.values(annotation);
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
    Object fields = JdtBindings.call(type, "fields");
    if (fields instanceof Object[] array) {
      for (Object field : array) {
        for (Object annotation : glassBoxFor(JdtBindings.call(field, "getAnnotations"))) {
          Map<String, Object> values = JdtBindings.values(annotation);
          Object fieldType = JdtBindings.field(field, "type");
          Object erased = fieldType == null ? null : JdtBindings.call(fieldType, "erasure");
          if (values != null && erased != null) {
            result.add(new Declaration(JdtBindings.erasedName(erased), values));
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
      String name = JdtBindings.annotationName(annotation);
      if (GLASSBOX_FOR.equals(name)) {
        result.add(annotation);
      } else if (GLASSBOX_FOR_LIST.equals(name)) {
        Map<String, Object> raw = JdtBindings.rawValues(annotation);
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
      String declared,
      GlassBoxForSpec spec,
      Object binding,
      Object owner,
      Object accessing,
      String accessingName,
      Path accessingFile) {
    String ownerName = JdtBindings.erasedName(owner);
    if (JdtBindings.isType(binding)) {
      String name = JdtBindings.erasedName(binding);
      if (declared.equals(name) || declared.startsWith(name + ".")) {
        return true;
      }
      Object enclosing = JdtBindings.call(binding, "enclosingType");
      return enclosing != null
          && declared.equals(JdtBindings.erasedName(enclosing))
          && (spec.selectsAll()
              || AccessShape.matches(
                  spec.types(), JdtBindings.string(JdtBindings.call(binding, "sourceName"))));
    }
    if (!declared.equals(ownerName)
        && !(spec.inherited()
            && isInherited(declared, owner, accessing, accessingName, accessingFile))) {
      return false;
    }
    boolean all = spec.selectsAll();
    if (binding.getClass().getSimpleName().contains("FieldBinding")) {
      return all
          || AccessShape.matches(
              spec.fields(), JdtBindings.string(JdtBindings.field(binding, "name")));
    }
    if (Boolean.TRUE.equals(JdtBindings.call(binding, "isConstructor"))) {
      return declared.equals(ownerName)
          && (all
              || AccessShape.matches(
                  spec.constructors(),
                  "(" + JdtBindings.parameters(genericDeclaration(binding)) + ")"));
    }
    return all
        || AccessShape.matches(
            spec.methods(), JdtBindings.string(JdtBindings.field(binding, "selector")));
  }

  /** The build opens the superclasses of the declared type that lie in its library. */
  private static boolean isInherited(
      String declared, Object owner, Object accessing, String accessingName, Path accessingFile) {
    Object type = JdtBindings.type(JdtBindings.field(accessing, "scope"), declared);
    return type != null
        && AccessShape.isSuperclassInLibrary(
            type,
            owner,
            t -> JdtBindings.call(t, "superclass"),
            JdtBindings::erasedName,
            t -> library(t, accessingName, accessingFile));
  }

  private static @Nullable Path library(Object type, String accessingName, Path accessingFile) {
    Object outermost = outermost(type);
    return AccessShape.library(
        JdtBindings.location(outermost, accessingName, accessingFile),
        JdtBindings.binaryName(outermost));
  }

  // ------------------------------------------------------------------ shared

  private static boolean reachable(
      Visibility visibility, Object binding, Object owner, Object accessing) {
    Object declaring =
        JdtBindings.isType(binding) ? JdtBindings.call(binding, "enclosingType") : owner;
    boolean samePackage =
        JdtBindings.packageName(JdtBindings.isType(binding) ? binding : owner)
            .equals(JdtBindings.packageName(accessing));
    return AccessShape.reachable(
        visibility, samePackage, () -> declaring != null && isSubclass(accessing, declaring));
  }

  private static boolean isSubclass(Object accessing, Object declaring) {
    return AccessShape.isSubclass(
        accessing,
        declaring,
        t -> JdtBindings.call(t, "enclosingType"),
        t -> JdtBindings.call(t, "superclass"),
        JdtBindings::erasedName);
  }

  /**
   * A method reached through a parameterized type, as declared: the build matches its erased
   * descriptor.
   */
  static Object genericDeclaration(Object method) {
    Object original = JdtBindings.call(method, "original");
    return original == null ? method : original;
  }

  private static Object outermost(Object type) {
    return AccessShape.outermost(type, t -> JdtBindings.call(t, "enclosingType"));
  }
}
