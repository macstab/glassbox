/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.EnumSet;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.Names;
import com.macstab.glassbox.rules.Visibility;

/** Builds neutral {@link ElementInfo}s from pass-1 class models. */
public final class ElementFactory {

  private final ClassIndex index;

  /**
   * Creates a factory.
   *
   * @param index the index used to find enclosing classes
   */
  public ElementFactory(ClassIndex index) {
    this.index = index;
  }

  /**
   * Describes a class as an element. Nested classes take their visibility from their own {@code
   * InnerClasses} entry, as javac does.
   *
   * @param info the class
   * @return the element
   */
  public ElementInfo type(ClassInfo info) {
    Set<ElementInfo.Flag> flags = EnumSet.noneOf(ElementInfo.Flag.class);
    int access = info.access();
    ElementKind enclosingKind = null;
    var own = info.ownEntry();
    if (own.isPresent()) {
      access = own.get().access();
      String outer = own.get().outerName();
      enclosingKind =
          outer == null
              ? ElementKind.CLASS
              : index.resolve(outer).map(ClassInfo::kind).orElse(ElementKind.CLASS);
    } else if (info.hasEnclosingMethod()) {
      enclosingKind = ElementKind.CLASS;
    }
    if (info.isLocalOrAnonymous()) {
      flags.add(ElementInfo.Flag.LOCAL_OR_ANONYMOUS);
    }
    addCommonFlags(access, flags);
    String binaryName = Names.binaryName(info.name());
    return new ElementInfo(
        info.kind(),
        binaryName,
        Names.simpleName(binaryName),
        "",
        Visibility.ofAccess(access),
        enclosingKind,
        flags);
  }

  /**
   * Describes a field as an element.
   *
   * @param owner the declaring class
   * @param field the field
   * @return the element
   */
  public ElementInfo field(ClassInfo owner, ClassInfo.FieldInfo field) {
    Set<ElementInfo.Flag> flags = EnumSet.noneOf(ElementInfo.Flag.class);
    addCommonFlags(field.access(), flags);
    if (field.constant() && (field.access() & Opcodes.ACC_STATIC) != 0) {
      flags.add(ElementInfo.Flag.CONSTANT);
    }
    return member(
        owner, ElementKind.FIELD, field.name(), field.descriptor(), field.access(), flags);
  }

  /**
   * Describes a method or constructor as an element.
   *
   * @param owner the declaring class
   * @param method the method
   * @return the element
   */
  public ElementInfo method(ClassInfo owner, ClassInfo.MethodInfo method) {
    Set<ElementInfo.Flag> flags = EnumSet.noneOf(ElementInfo.Flag.class);
    addCommonFlags(method.access(), flags);
    if ((method.access() & Opcodes.ACC_BRIDGE) != 0) {
      flags.add(ElementInfo.Flag.SYNTHETIC);
    }
    String componentDescriptor = owner.recordComponents().get(method.name());
    if (componentDescriptor != null && method.descriptor().equals("()" + componentDescriptor)) {
      flags.add(ElementInfo.Flag.RECORD_ACCESSOR);
    }
    ElementKind kind =
        "<init>".equals(method.name()) ? ElementKind.CONSTRUCTOR : ElementKind.METHOD;
    return member(owner, kind, method.name(), method.descriptor(), method.access(), flags);
  }

  private static ElementInfo member(
      ClassInfo owner,
      ElementKind kind,
      String name,
      String descriptor,
      int access,
      Set<ElementInfo.Flag> flags) {
    return new ElementInfo(
        kind,
        Names.binaryName(owner.name()),
        name,
        descriptor,
        Visibility.ofAccess(access),
        owner.kind(),
        flags);
  }

  private static void addCommonFlags(int access, Set<ElementInfo.Flag> flags) {
    if ((access & Opcodes.ACC_STATIC) != 0) {
      flags.add(ElementInfo.Flag.STATIC);
    }
    if ((access & Opcodes.ACC_FINAL) != 0) {
      flags.add(ElementInfo.Flag.FINAL);
    }
    if ((access & Opcodes.ACC_SYNTHETIC) != 0) {
      flags.add(ElementInfo.Flag.SYNTHETIC);
    }
  }

  /**
   * Returns the JVM access flags a class file uses for a type with the given source visibility.
   * Class files only know {@code ACC_PUBLIC} or nothing; javac writes {@code ACC_PUBLIC} for
   * protected nested classes.
   *
   * @param classAccess the current class access flags
   * @param visibility the source visibility
   * @return the class access flags
   */
  public static int classAccess(int classAccess, @Nullable Visibility visibility) {
    if (visibility == null) {
      return classAccess;
    }
    boolean isPublic = visibility == Visibility.PUBLIC || visibility == Visibility.PROTECTED;
    int cleared = classAccess & ~Opcodes.ACC_PUBLIC;
    return isPublic ? cleared | Opcodes.ACC_PUBLIC : cleared;
  }
}
