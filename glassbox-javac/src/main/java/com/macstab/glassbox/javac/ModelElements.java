/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.util.EnumSet;
import java.util.Set;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.Visibility;

/** Builds neutral {@link ElementInfo}s from javac's language model. */
final class ModelElements {

  private final Elements elements;
  private final Types types;

  ModelElements(Elements elements, Types types) {
    this.elements = elements;
    this.types = types;
  }

  /** Describes a type, field, method, constructor or record component. */
  @Nullable ElementInfo describe(Element element) {
    if (element instanceof TypeElement type) {
      return type(type);
    }
    if (element instanceof RecordComponentElement component) {
      return member(
          component.getEnclosingElement(),
          ElementKind.FIELD,
          component.getSimpleName().toString(),
          descriptor(component.asType()),
          Visibility.PRIVATE,
          EnumSet.of(ElementInfo.Flag.FINAL));
    }
    if (element instanceof VariableElement field
        && (field.getKind() == javax.lang.model.element.ElementKind.FIELD
            || field.getKind() == javax.lang.model.element.ElementKind.ENUM_CONSTANT)) {
      Set<ElementInfo.Flag> flags = flags(field);
      if (field.getConstantValue() != null && field.getModifiers().contains(Modifier.STATIC)) {
        flags.add(ElementInfo.Flag.CONSTANT);
      }
      return member(
          field.getEnclosingElement(),
          ElementKind.FIELD,
          field.getSimpleName().toString(),
          descriptor(field.asType()),
          visibility(field),
          flags);
    }
    if (element instanceof ExecutableElement method) {
      boolean constructor = method.getKind() == javax.lang.model.element.ElementKind.CONSTRUCTOR;
      Set<ElementInfo.Flag> flags = flags(method);
      if (isRecordAccessor(method)) {
        flags.add(ElementInfo.Flag.RECORD_ACCESSOR);
      }
      return member(
          method.getEnclosingElement(),
          constructor ? ElementKind.CONSTRUCTOR : ElementKind.METHOD,
          constructor ? "<init>" : method.getSimpleName().toString(),
          descriptor(method),
          visibility(method),
          flags);
    }
    return null;
  }

  ElementInfo type(TypeElement type) {
    Set<ElementInfo.Flag> flags = flags(type);
    NestingKind nesting = type.getNestingKind();
    ElementKind enclosingKind = null;
    if (nesting == NestingKind.LOCAL || nesting == NestingKind.ANONYMOUS) {
      flags.add(ElementInfo.Flag.LOCAL_OR_ANONYMOUS);
      enclosingKind = ElementKind.CLASS;
    } else if (nesting == NestingKind.MEMBER) {
      enclosingKind = kind(type.getEnclosingElement());
    }
    String binaryName = elements.getBinaryName(type).toString();
    return new ElementInfo(
        kind(type),
        binaryName,
        type.getSimpleName().toString(),
        "",
        visibility(type),
        enclosingKind,
        flags);
  }

  /** Tells whether a type has an implicitly declared constructor (default or canonical). */
  @Nullable ExecutableElement implicitConstructor(TypeElement type) {
    for (Element member : type.getEnclosedElements()) {
      if (member.getKind() == javax.lang.model.element.ElementKind.CONSTRUCTOR
          && elements.getOrigin(member) == Elements.Origin.MANDATED) {
        return (ExecutableElement) member;
      }
    }
    return null;
  }

  Visibility visibility(Element element) {
    Set<Modifier> modifiers = element.getModifiers();
    if (modifiers.contains(Modifier.PUBLIC)) {
      return Visibility.PUBLIC;
    }
    if (modifiers.contains(Modifier.PROTECTED)) {
      return Visibility.PROTECTED;
    }
    if (modifiers.contains(Modifier.PRIVATE)) {
      return Visibility.PRIVATE;
    }
    return Visibility.PACKAGE;
  }

  /**
   * The class that can carry a {@code @GlassBoxFor} for an access: the innermost class outside any
   * local or anonymous class, the class the source scan takes as the declaring class.
   */
  static TypeElement namedClass(TypeElement accessing) {
    TypeElement named = accessing;
    for (TypeElement current = accessing; current != null; current = enclosingType(current)) {
      if (current.getNestingKind() == NestingKind.LOCAL
          || current.getNestingKind() == NestingKind.ANONYMOUS) {
        named = enclosingType(current);
      }
    }
    return named;
  }

  /** The class directly around a type, or {@code null} for a top-level type. */
  static @Nullable TypeElement enclosingType(TypeElement type) {
    Element current = type.getEnclosingElement();
    while (!(current instanceof PackageElement)) {
      if (current instanceof TypeElement enclosing) {
        return enclosing;
      }
      current = current.getEnclosingElement();
    }
    return null;
  }

  private ElementInfo member(
      Element owner,
      ElementKind kind,
      String name,
      String descriptor,
      Visibility visibility,
      Set<ElementInfo.Flag> flags) {
    TypeElement ownerType = (TypeElement) owner;
    return new ElementInfo(
        kind,
        elements.getBinaryName(ownerType).toString(),
        name,
        descriptor,
        visibility,
        kind(ownerType),
        flags);
  }

  private boolean isRecordAccessor(ExecutableElement method) {
    Element owner = method.getEnclosingElement();
    if (owner.getKind() != javax.lang.model.element.ElementKind.RECORD
        || !method.getParameters().isEmpty()) {
      return false;
    }
    for (RecordComponentElement component : ((TypeElement) owner).getRecordComponents()) {
      if (component.getSimpleName().contentEquals(method.getSimpleName())) {
        return true;
      }
    }
    return false;
  }

  private static Set<ElementInfo.Flag> flags(Element element) {
    Set<ElementInfo.Flag> flags = EnumSet.noneOf(ElementInfo.Flag.class);
    if (element.getModifiers().contains(Modifier.STATIC)) {
      flags.add(ElementInfo.Flag.STATIC);
    }
    if (element.getModifiers().contains(Modifier.FINAL)) {
      flags.add(ElementInfo.Flag.FINAL);
    }
    return flags;
  }

  private static @Nullable ElementKind kind(Element element) {
    return switch (element.getKind()) {
      case CLASS -> ElementKind.CLASS;
      case INTERFACE -> ElementKind.INTERFACE;
      case ANNOTATION_TYPE -> ElementKind.ANNOTATION_TYPE;
      case ENUM -> ElementKind.ENUM;
      case RECORD -> ElementKind.RECORD;
      default -> null;
    };
  }

  /** Returns the JVM descriptor of a method or constructor as javac sees it, after erasure. */
  String descriptor(ExecutableElement method) {
    StringBuilder descriptor = new StringBuilder("(");
    for (VariableElement parameter : method.getParameters()) {
      descriptor.append(descriptor(parameter.asType()));
    }
    return descriptor.append(')').append(descriptor(method.getReturnType())).toString();
  }

  private String descriptor(TypeMirror type) {
    TypeMirror erased = types.erasure(type);
    return switch (erased.getKind()) {
      case BOOLEAN -> "Z";
      case BYTE -> "B";
      case CHAR -> "C";
      case SHORT -> "S";
      case INT -> "I";
      case LONG -> "J";
      case FLOAT -> "F";
      case DOUBLE -> "D";
      case VOID -> "V";
      case ARRAY -> "[" + descriptor(((ArrayType) erased).getComponentType());
      case DECLARED -> {
        TypeElement element = (TypeElement) ((DeclaredType) erased).asElement();
        yield "L" + elements.getBinaryName(element).toString().replace('.', '/') + ";";
      }
      default -> "Ljava/lang/Object;";
    };
  }
}
