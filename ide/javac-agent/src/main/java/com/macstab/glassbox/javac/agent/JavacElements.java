/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.tools.JavaFileObject;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.agent.Reflection;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.Visibility;

/**
 * Element-model access to javac's symbols, through {@code javax.lang.model}: javac's symbols are
 * its elements. Only the environment of the access (file and accessing class) is read by
 * reflection, through {@link Reflection}. {@link JavacAccess} reads this data; it does not read
 * symbols itself.
 */
final class JavacElements {

  private JavacElements() {}

  static @Nullable Object call(@Nullable Object target, String name) {
    return Reflection.call(target, name);
  }

  static @Nullable Object field(@Nullable Object target, String name) {
    return Reflection.field(target, name);
  }

  static @Nullable String file(Object env) {
    if (!(field(field(env, "toplevel"), "sourcefile") instanceof JavaFileObject source)) {
      return null;
    }
    URI uri = source.toUri();
    if ("file".equals(uri.getScheme())) {
      return Path.of(uri).toString();
    }
    return uri.getPath() != null ? uri.getPath() : source.getName();
  }

  /**
   * The file on the disk a type comes from: its source file, else its class file or the jar of
   * that. javac names the source file a class file was compiled from by its name only.
   *
   * @param type a top-level type
   * @return the file, {@code null} if javac names none on the disk
   */
  static @Nullable Path location(Object type) {
    Path source = onDisk(field(type, "sourcefile"));
    return source != null ? source : onDisk(field(type, "classfile"));
  }

  private static @Nullable Path onDisk(@Nullable Object file) {
    if (!(file instanceof JavaFileObject object)) {
      return null;
    }
    URI uri = object.toUri();
    if ("file".equals(uri.getScheme())) {
      return Path.of(uri);
    }
    // A class in a jar: jar:file:/lib.jar!/com/acme/Calc.class.
    String part = uri.getRawSchemeSpecificPart();
    int entry = part.indexOf("!/");
    return "jar".equals(uri.getScheme()) && part.startsWith("file:") && entry > 0
        ? Path.of(URI.create(part.substring(0, entry)))
        : null;
  }

  static @Nullable TypeElement enclosingType(Element element) {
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

  /**
   * The type a qualified name denotes, looked up in the packages the compilation has entered:
   * javac's symbol table is not reachable from the symbols, their module is. A compilation below
   * source 9 has no modules, but its packages still belong to the one module javac gives it, which
   * {@link PackageElement#getEnclosingElement()} does not return for it.
   *
   * @param known a type of the same compilation
   * @param name the qualified name, nested types separated by dots
   * @return the type, {@code null} if none of the entered packages has it
   */
  static @Nullable TypeElement typeNamed(TypeElement known, String name) {
    Element module = (Element) field(packageOf(known), "modle");
    for (Element pkg : module.getEnclosedElements()) {
      String prefix = ((PackageElement) pkg).getQualifiedName() + ".";
      if (name.startsWith(prefix)) {
        Element current = pkg;
        for (String simple : name.substring(prefix.length()).split("\\.")) {
          current = member(current, simple);
        }
        if (current instanceof TypeElement type) {
          return type;
        }
      }
    }
    return null;
  }

  private static Element packageOf(Element element) {
    Element current = element;
    while (!(current instanceof PackageElement)) {
      current = current.getEnclosingElement();
    }
    return current;
  }

  private static @Nullable Element member(@Nullable Element container, String simpleName) {
    if (container == null) {
      return null;
    }
    for (Element member : container.getEnclosedElements()) {
      if (member.getSimpleName().contentEquals(simpleName)) {
        return member;
      }
    }
    return null;
  }

  static @Nullable TypeElement superclass(TypeElement type) {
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

  static String packageName(TypeElement type) {
    for (Element current = type; current != null; current = current.getEnclosingElement()) {
      if (current instanceof PackageElement pkg) {
        return pkg.getQualifiedName().toString();
      }
    }
    return "";
  }

  /** The element of a class type, {@code null} for any other type. */
  static @Nullable TypeElement declared(TypeMirror type) {
    return type instanceof DeclaredType declared ? (TypeElement) declared.asElement() : null;
  }

  /** The element of the class a member of an annotation holds, {@code null} if it is not set. */
  static @Nullable TypeElement typeElement(AnnotationMirror annotation, String member) {
    for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry :
        annotation.getElementValues().entrySet()) {
      if (entry.getKey().getSimpleName().contentEquals(member)) {
        return declared((TypeMirror) entry.getValue().getValue());
      }
    }
    return null;
  }

  static @Nullable String typeName(TypeMirror type) {
    TypeElement element = declared(type);
    if (element != null) {
      return element.getQualifiedName().toString();
    }
    if (type.getKind().isPrimitive() || type.getKind() == TypeKind.VOID) {
      return type.toString();
    }
    return null;
  }

  static @Nullable ElementInfo describe(Element element, TypeElement owner) {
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

  static String parameters(ExecutableElement method) {
    List<String> names = new ArrayList<>();
    for (VariableElement parameter : method.getParameters()) {
      names.add(erasedName(parameter.asType()));
    }
    return String.join(", ", names);
  }

  /**
   * The name of a type's erasure, as the build reads it from the descriptor: a type variable is its
   * first bound, an array its erased component. The kind decides first: javac's intersection type
   * is also a {@link javax.lang.model.type.DeclaredType}, of a synthetic class without a name.
   */
  private static String erasedName(TypeMirror type) {
    return switch (type.getKind()) {
      case ARRAY -> erasedName(((ArrayType) type).getComponentType()) + "[]";
      case TYPEVAR -> erasedName(((TypeVariable) type).getUpperBound());
      case INTERSECTION -> erasedName(((IntersectionType) type).getBounds().get(0));
      default -> Objects.requireNonNullElseGet(typeName(type), type::toString);
    };
  }

  // ------------------------------------------------------------- annotations

  static @Nullable AnnotationMirror annotation(Element element, String type) {
    for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
      if (type.equals(annotationName(annotation))) {
        return annotation;
      }
    }
    return null;
  }

  /**
   * Tells whether the type of an annotation is on the class path of the compilation. Read from a
   * class file of a library, an annotation whose type is missing is known by its name only: its
   * type fails to complete, and javac gives it an error type from then on.
   */
  static boolean resolves(AnnotationMirror annotation) {
    return annotation.getAnnotationType().asElement().asType().getKind() != TypeKind.ERROR;
  }

  static @Nullable String annotationName(AnnotationMirror annotation) {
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
}
