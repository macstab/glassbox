/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * An element in the neutral model: a type or a member of a type.
 *
 * <p>Adapters build it from ASM class files or from javac elements. All names are binary names with
 * dots as package separators, for example {@code com.acme.Outer$Inner}.
 *
 * @param kind the element kind
 * @param ownerName the binary name of the type itself (for types) or of the declaring type (for
 *     members)
 * @param name the simple name of the type, or the member name ({@code <init>} for constructors)
 * @param descriptor the JVM descriptor for members, empty for types
 * @param visibility the current visibility
 * @param ownerKind the kind of the declaring type for members, or of the enclosing type for nested
 *     types; {@code null} for top-level types
 * @param flags additional facts about the element
 */
public record ElementInfo(
    ElementKind kind,
    String ownerName,
    String name,
    String descriptor,
    Visibility visibility,
    @Nullable ElementKind ownerKind,
    Set<Flag> flags) {

  /** Additional facts about an element. */
  public enum Flag {
    /** The element is static. */
    STATIC,
    /** The element is final. */
    FINAL,
    /** The element is synthetic or a bridge. */
    SYNTHETIC,
    /** The type is a local or anonymous class. */
    LOCAL_OR_ANONYMOUS,
    /** The field is a compile-time constant ({@code ConstantValue} attribute). */
    CONSTANT,
    /** The method is the accessor of a record component. */
    RECORD_ACCESSOR
  }

  /**
   * Creates an element, copying the flags.
   *
   * @param kind the element kind
   * @param ownerName the binary owner name
   * @param name the simple or member name
   * @param descriptor the JVM descriptor, empty for types
   * @param visibility the current visibility
   * @param ownerKind the kind of the declaring or enclosing type
   * @param flags additional facts
   */
  public ElementInfo {
    Objects.requireNonNull(kind, "kind");
    Objects.requireNonNull(ownerName, "ownerName");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(descriptor, "descriptor");
    Objects.requireNonNull(visibility, "visibility");
    flags = flags.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(flags));
  }

  /**
   * Tells whether a flag is set.
   *
   * @param flag the flag
   * @return {@code true} if set
   */
  public boolean has(Flag flag) {
    return flags.contains(flag);
  }

  /**
   * Tells whether this element is a top-level type.
   *
   * @return {@code true} for types without an enclosing type
   */
  public boolean isTopLevelType() {
    return kind.isType() && ownerKind == null;
  }

  /**
   * Returns the package of the declaring type.
   *
   * @return the package name, empty for the unnamed package
   */
  public String packageName() {
    int dot = ownerName.lastIndexOf('.');
    return dot < 0 ? "" : ownerName.substring(0, dot);
  }

  /**
   * Returns the simple name of the declaring type (for types: the type itself).
   *
   * @return the simple name
   */
  public String ownerSimpleName() {
    return Names.simpleName(ownerName);
  }

  /**
   * Returns the simple name of the outermost enclosing type.
   *
   * @return the outermost simple name
   */
  public String outerSimpleName() {
    String withoutPackage = ownerName.substring(ownerName.lastIndexOf('.') + 1);
    int dollar = withoutPackage.indexOf('$');
    return dollar < 0 ? withoutPackage : withoutPackage.substring(0, dollar);
  }

  /**
   * Returns the Java type of a field, for example {@code char[]} or {@code java.lang.String}.
   *
   * @return the field type, empty for other kinds
   */
  public String fieldType() {
    return kind == ElementKind.FIELD ? Descriptors.toJavaType(descriptor) : "";
  }

  /**
   * Returns a readable name, for example {@code com.acme.Calc.apply(java.math.BigDecimal)}.
   *
   * @return the display name
   */
  public String displayName() {
    String owner = Names.sourceName(ownerName);
    return switch (kind) {
      case FIELD -> owner + "." + name;
      case METHOD -> owner + "." + name + "(" + Descriptors.toJavaParameters(descriptor) + ")";
      case CONSTRUCTOR -> owner + "(" + Descriptors.toJavaParameters(descriptor) + ")";
      default -> owner;
    };
  }
}
