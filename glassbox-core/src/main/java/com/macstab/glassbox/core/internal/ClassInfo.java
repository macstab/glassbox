/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.rules.ElementKind;

/**
 * What pass 1 knows about one class file.
 *
 * @param name internal name, for example {@code com/acme/Outer$Inner}
 * @param access class access flags
 * @param superName internal name of the superclass, {@code null} for {@code java/lang/Object}
 * @param interfaces internal names of the directly implemented interfaces
 * @param annotations descriptors of all annotations on the class
 * @param glassBox raw {@code @GlassBox} attribute values, or {@code null} if not annotated
 * @param fields declared fields
 * @param methods declared methods and constructors
 * @param innerClasses all {@code InnerClasses} entries of this class file
 * @param recordComponents names and descriptors of record components
 * @param hasEnclosingMethod whether the class has an {@code EnclosingMethod} attribute
 * @param callSites virtual and interface call sites in the class's code
 * @param permittedSubclasses the {@code PermittedSubclasses} of a sealed class, empty otherwise
 */
public record ClassInfo(
    String name,
    int access,
    @Nullable String superName,
    List<String> interfaces,
    List<String> annotations,
    @Nullable Map<String, Object> glassBox,
    List<FieldInfo> fields,
    List<MethodInfo> methods,
    List<InnerClassEntry> innerClasses,
    Map<String, String> recordComponents,
    boolean hasEnclosingMethod,
    Set<CallSite> callSites,
    List<String> permittedSubclasses) {

  /**
   * A declared field.
   *
   * @param name the field name
   * @param descriptor the field descriptor
   * @param access the access flags
   * @param annotations descriptors of all annotations on the field
   * @param glassBox raw {@code @GlassBox} attribute values, or {@code null}
   * @param constant whether the field has a {@code ConstantValue} attribute
   */
  public record FieldInfo(
      String name,
      String descriptor,
      int access,
      List<String> annotations,
      @Nullable Map<String, Object> glassBox,
      boolean constant) {}

  /**
   * A declared method or constructor.
   *
   * @param name the method name, {@code <init>} for constructors
   * @param descriptor the method descriptor
   * @param access the access flags
   * @param annotations descriptors of all annotations on the method
   * @param glassBox raw {@code @GlassBox} attribute values, or {@code null}
   */
  public record MethodInfo(
      String name,
      String descriptor,
      int access,
      List<String> annotations,
      @Nullable Map<String, Object> glassBox) {

    /**
     * Tells whether this is an instance method that takes part in virtual dispatch candidates.
     *
     * @return {@code true} for non-static methods other than constructors and initializers
     */
    public boolean isInstanceMethod() {
      return (access & Opcodes.ACC_STATIC) == 0 && !name.startsWith("<");
    }

    /**
     * Tells whether this is a bridge method the compiler generated for an override.
     *
     * @return {@code true} if {@code ACC_BRIDGE} is set
     */
    public boolean isBridge() {
      return (access & Opcodes.ACC_BRIDGE) != 0;
    }
  }

  /**
   * One entry of the {@code InnerClasses} attribute.
   *
   * @param name internal name of the nested class
   * @param outerName internal name of the enclosing class, {@code null} for local and anonymous
   *     classes
   * @param innerName simple name, {@code null} for anonymous classes
   * @param access the access flags as declared in source
   */
  public record InnerClassEntry(
      String name, @Nullable String outerName, @Nullable String innerName, int access) {

    /**
     * Tells whether the entry describes a local or anonymous class.
     *
     * @return {@code true} if the class has no enclosing class or no simple name
     */
    public boolean isLocalOrAnonymous() {
      return outerName == null || innerName == null;
    }
  }

  /**
   * A call site that dispatches virtually.
   *
   * @param owner internal name of the referenced class
   * @param name the method name
   * @param descriptor the method descriptor
   */
  public record CallSite(String owner, String name, String descriptor) {}

  /**
   * Returns the entry of the {@code InnerClasses} attribute that describes this class itself.
   *
   * @return the own entry, or empty for top-level classes
   */
  public Optional<InnerClassEntry> ownEntry() {
    return innerClasses.stream().filter(entry -> entry.name().equals(name)).findFirst();
  }

  /**
   * Tells whether this class is local or anonymous.
   *
   * @return {@code true} for local and anonymous classes
   */
  public boolean isLocalOrAnonymous() {
    return hasEnclosingMethod || ownEntry().map(InnerClassEntry::isLocalOrAnonymous).orElse(false);
  }

  /**
   * Tells whether this is an inner member class: a member class that is not static, whose
   * constructors javac gives the enclosing instance as a synthetic first parameter.
   *
   * @return {@code true} if its own {@code InnerClasses} entry has an outer class and no {@code
   *     ACC_STATIC}
   */
  public boolean isInnerMember() {
    return ownEntry()
        .filter(entry -> entry.outerName() != null && (entry.access() & Opcodes.ACC_STATIC) == 0)
        .isPresent();
  }

  /**
   * Tells whether the class or interface is sealed.
   *
   * @return {@code true} if it has a {@code PermittedSubclasses} attribute
   */
  public boolean isSealed() {
    return !permittedSubclasses.isEmpty();
  }

  /**
   * Tells whether this class file is an interface or an annotation type.
   *
   * @return {@code true} for interfaces and annotation types
   */
  public boolean isInterface() {
    return (access & Opcodes.ACC_INTERFACE) != 0;
  }

  /**
   * Returns the kind of this class.
   *
   * @return the element kind
   */
  public ElementKind kind() {
    if ((access & Opcodes.ACC_ANNOTATION) != 0) {
      return ElementKind.ANNOTATION_TYPE;
    }
    if ((access & Opcodes.ACC_INTERFACE) != 0) {
      return ElementKind.INTERFACE;
    }
    if ((access & Opcodes.ACC_ENUM) != 0) {
      return ElementKind.ENUM;
    }
    if ("java/lang/Record".equals(superName)) {
      return ElementKind.RECORD;
    }
    return ElementKind.CLASS;
  }

  /**
   * Returns the package in internal form.
   *
   * @return the package, for example {@code com/acme}, empty for the unnamed package
   */
  public String packageName() {
    int slash = name.lastIndexOf('/');
    return slash < 0 ? "" : name.substring(0, slash);
  }

  /**
   * Finds a declared method.
   *
   * @param methodName the name
   * @param descriptor the descriptor
   * @return the method, or empty
   */
  public Optional<MethodInfo> method(String methodName, String descriptor) {
    return methods.stream()
        .filter(m -> m.name().equals(methodName) && m.descriptor().equals(descriptor))
        .findFirst();
  }
}
