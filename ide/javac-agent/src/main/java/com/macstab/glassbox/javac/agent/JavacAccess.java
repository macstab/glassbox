/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.tools.JavaFileObject;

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
 * The GlassBox decision on the symbols of javac.
 *
 * <p>Same rules as the agent of the Eclipse compiler: access kinds ({@code allow}/{@code deny}) are
 * left to the build, and {@code @GlassBoxFor} is read from fields and from the test class. {@link
 * JavacElements} reads the symbols; this class only decides.
 */
final class JavacAccess {

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  private static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";
  private static final String GLASSBOX_FOR_LIST = "com.macstab.glassbox.api.GlassBoxFor.List";

  private JavacAccess() {}

  static boolean allows(Object symbol, Object env) {
    if (!(symbol instanceof Element element)) {
      return false;
    }
    String file = JavacElements.file(env);
    if (file == null) {
      return false;
    }
    Path source = Path.of(file);
    Policy policy = PolicyFiles.near(source);
    if (!TestSources.isTest(file, policy.testSourceRoots())) {
      return false;
    }
    if (!(JavacElements.field(JavacElements.field(env, "enclClass"), "sym")
        instanceof TypeElement accessing)) {
      return false;
    }
    TypeElement owner =
        element instanceof TypeElement type ? type : JavacElements.enclosingType(element);
    if (owner == null) {
      return false;
    }
    ElementInfo info = JavacElements.describe(element, owner);
    if (info == null) {
      return false;
    }
    String testClass = JavacElements.binaryName(outermost(accessing));
    return (glassBox(element, owner, info, accessing, testClass, source, policy)
            && declaredInModule(owner, source))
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
    Policy policy = PolicyFiles.near(Path.of(file));
    if (!TestSources.isTest(file, policy.testSourceRoots())) {
      return false;
    }
    if (JavacElements.call(diagnostic, "getArgs") instanceof Object[] args
        && args.length > 0
        && args[0] instanceof TypeElement sealed) {
      return unsealed(sealed);
    }
    // Local and anonymous classes: the diagnostic points at the class.
    Object position = JavacElements.call(diagnostic, "getDiagnosticPosition");
    Object tree = JavacElements.call(position, "getTree");
    Object type = JavacElements.field(tree, "sym");
    if (type == null) {
      type = JavacElements.field(JavacElements.field(tree, "def"), "sym");
    }
    if (!(type instanceof TypeElement local)) {
      return false;
    }
    TypeElement superclass = JavacElements.superclass(local);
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
    Map<String, Object> values = JavacElements.values(JavacElements.annotation(type, GLASSBOX));
    return values != null && Boolean.TRUE.equals(values.get("unseal"));
  }

  // ---------------------------------------------------------------- @GlassBox

  private static boolean glassBox(
      Element element,
      TypeElement owner,
      ElementInfo info,
      TypeElement accessing,
      String testClass,
      Path source,
      Policy policy) {
    AnnotationMirror annotation = JavacElements.annotation(element, GLASSBOX);
    Map<String, Object> values = JavacElements.values(annotation);
    if (values == null) {
      // A member is selected by its owner's annotation, a nested type by its enclosing type's.
      TypeElement declaring =
          element instanceof TypeElement type ? JavacElements.enclosingType(type) : owner;
      AnnotationMirror onDeclaring =
          declaring == null ? null : JavacElements.annotation(declaring, GLASSBOX);
      Map<String, Object> onType = JavacElements.values(onDeclaring);
      String selector =
          switch (info.kind()) {
            case FIELD -> "fields";
            case CONSTRUCTOR -> "constructors";
            case CLASS -> "types";
            default -> "methods";
          };
      if (onType != null
          && (Boolean.TRUE.equals(onType.get("all"))
              || Boolean.TRUE.equals(onType.get(selector)))) {
        values = onType;
        annotation = onDeclaring;
      }
    }
    if (values == null || !usesGlassBox(source, annotation)) {
      return false;
    }
    Diagnostics diagnostics = new Diagnostics(policy);
    GlassBoxSpec spec = GlassBoxSpec.parse(values, info, diagnostics);
    return reachable(spec.visibility(), element, owner, accessing)
        && AccessDecider.checkTestClass(testClass, info, diagnostics)
        && spec.access().allows(testClass, PlaceholderContext.of(info, policy.moduleName()));
  }

  /**
   * Tells whether the project of the accessing file uses GlassBox, as the build does: only a module
   * with the plugin gets the test copy that opens members, and the plugin writes its {@code
   * policy.json}. Before the first build there is none, so the annotation resolving in the
   * accessing compilation decides: a dependency built with GlassBox keeps {@code @GlassBox} in its
   * class files, but a module without GlassBox does not have the annotation type. A
   * {@code @GlassBoxFor} needs no such check: it is in the test's own source, where it is only read
   * if it resolves.
   */
  private static boolean usesGlassBox(Path source, AnnotationMirror annotation) {
    return PolicyFiles.exists(source) || JavacElements.resolves(annotation);
  }

  /**
   * Tells whether the accessing file's module declares the owner: the build opens a member that
   * GlassBox annotates only for the tests of that module; the tests of every other module need a
   * declaration with GlassBoxFor.
   */
  private static boolean declaredInModule(TypeElement owner, Path source) {
    TypeElement type = outermost(owner);
    return Modules.declares(
        source, JavacElements.location(type), type.getQualifiedName().toString());
  }

  // ------------------------------------------------------------- @GlassBoxFor

  private static boolean glassBoxFor(
      Element element,
      TypeElement owner,
      TypeElement accessing,
      String testClass,
      ElementInfo info,
      Policy policy) {
    for (TypeElement current = accessing;
        current != null;
        current = JavacElements.enclosingType(current)) {
      for (TypeElement declaring = current;
          declaring != null;
          declaring = JavacElements.superclass(declaring)) {
        for (Declaration declaration : declarations(declaring)) {
          GlassBoxForSpec spec =
              GlassBoxForSpec.parse(declaration.values(), "", new Diagnostics(policy));
          if (covers(declaration, spec, element, owner)
              && reachable(spec.visibility(), element, owner, accessing)) {
            return AccessDecider.checkTestClass(testClass, info, new Diagnostics(policy));
          }
        }
      }
    }
    return false;
  }

  /**
   * A declared type: its qualified name and, if the declaration holds the type itself rather than a
   * name, its element. A name is looked up only where no element is at hand.
   */
  private record Declaration(
      String type, @Nullable TypeElement element, Map<String, Object> values) {}

  private static List<Declaration> declarations(TypeElement type) {
    List<Declaration> result = new ArrayList<>();
    for (AnnotationMirror annotation : glassBoxFor(type)) {
      Map<String, Object> values = JavacElements.values(annotation);
      if (values == null) {
        continue;
      }
      String target = null;
      TypeElement element = null;
      if (values.get("typeName") instanceof String binary && !binary.isBlank()) {
        target = binary.replace('$', '.');
      } else if (values.get("type") instanceof String name && !name.equals("void")) {
        target = name;
        element = JavacElements.typeElement(annotation, "type");
      }
      if (target != null) {
        result.add(new Declaration(target, element, values));
      }
    }
    for (Element member : type.getEnclosedElements()) {
      if (member.getKind() != javax.lang.model.element.ElementKind.FIELD) {
        continue;
      }
      for (AnnotationMirror annotation : glassBoxFor(member)) {
        Map<String, Object> values = JavacElements.values(annotation);
        String fieldType = JavacElements.typeName(member.asType());
        if (values != null && fieldType != null) {
          result.add(new Declaration(fieldType, JavacElements.declared(member.asType()), values));
        }
      }
    }
    return result;
  }

  private static List<AnnotationMirror> glassBoxFor(Element element) {
    List<AnnotationMirror> result = new ArrayList<>();
    for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
      String name = JavacElements.annotationName(annotation);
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
      Declaration declaration, GlassBoxForSpec spec, Element element, TypeElement owner) {
    String declared = declaration.type();
    String ownerName = owner.getQualifiedName().toString();
    if (element instanceof TypeElement type) {
      String name = type.getQualifiedName().toString();
      if (declared.equals(name) || declared.startsWith(name + ".")) {
        return true;
      }
      TypeElement enclosing = JavacElements.enclosingType(type);
      return enclosing != null
          && declared.equals(enclosing.getQualifiedName().toString())
          && (spec.selectsAll()
              || AccessShape.matches(spec.types(), type.getSimpleName().toString()));
    }
    if (!declared.equals(ownerName) && !(spec.inherited() && isInherited(declaration, owner))) {
      return false;
    }
    boolean all = spec.selectsAll();
    String name = element.getSimpleName().toString();
    return switch (element.getKind()) {
      case FIELD, ENUM_CONSTANT -> all || AccessShape.matches(spec.fields(), name);
      case CONSTRUCTOR ->
          declared.equals(ownerName)
              && (all
                  || AccessShape.matches(
                      spec.constructors(),
                      "(" + JavacElements.parameters((ExecutableElement) element) + ")"));
      case METHOD -> all || AccessShape.matches(spec.methods(), name);
      default -> false;
    };
  }

  /** The build opens the superclasses of the declared type that lie in its library. */
  private static boolean isInherited(Declaration declaration, TypeElement owner) {
    TypeElement type =
        declaration.element() != null
            ? declaration.element()
            : JavacElements.typeNamed(owner, declaration.type());
    return type != null
        && AccessShape.isSuperclassInLibrary(
            type,
            owner,
            JavacElements::superclass,
            JavacAccess::qualifiedName,
            JavacAccess::library);
  }

  private static String qualifiedName(TypeElement type) {
    return type.getQualifiedName().toString();
  }

  private static @Nullable Path library(TypeElement type) {
    TypeElement outermost = outermost(type);
    return AccessShape.library(
        JavacElements.location(outermost), JavacElements.binaryName(outermost));
  }

  // ------------------------------------------------------------------ shared

  private static boolean reachable(
      Visibility visibility, Element element, TypeElement owner, TypeElement accessing) {
    TypeElement declaring =
        element instanceof TypeElement type ? JavacElements.enclosingType(type) : owner;
    boolean samePackage =
        JavacElements.packageName(owner).equals(JavacElements.packageName(accessing));
    return AccessShape.reachable(
        visibility, samePackage, () -> declaring != null && isSubclass(accessing, declaring));
  }

  private static boolean isSubclass(TypeElement accessing, TypeElement declaring) {
    return AccessShape.isSubclass(
        accessing,
        declaring,
        JavacElements::enclosingType,
        JavacElements::superclass,
        type -> type.getQualifiedName().toString());
  }

  private static TypeElement outermost(TypeElement type) {
    return AccessShape.outermost(type, JavacElements::enclosingType);
  }
}
