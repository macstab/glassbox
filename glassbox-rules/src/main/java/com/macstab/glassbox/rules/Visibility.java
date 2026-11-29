/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Locale;
import java.util.Optional;

/** Java access levels, ordered from the most restrictive to the widest. */
public enum Visibility {
  /** {@code private}. */
  PRIVATE,
  /** Package-private (no modifier). */
  PACKAGE,
  /** {@code protected}. */
  PROTECTED,
  /** {@code public}. */
  PUBLIC;

  /** JVM access flag {@code ACC_PUBLIC}. */
  public static final int ACC_PUBLIC = 0x0001;

  /** JVM access flag {@code ACC_PRIVATE}. */
  public static final int ACC_PRIVATE = 0x0002;

  /** JVM access flag {@code ACC_PROTECTED}. */
  public static final int ACC_PROTECTED = 0x0004;

  private static final int VISIBILITY_MASK = ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED;

  /**
   * Reads the visibility from JVM access flags.
   *
   * @param access the access flags of a class, field, method or {@code InnerClasses} entry
   * @return the visibility encoded in the flags
   */
  public static Visibility ofAccess(int access) {
    if ((access & ACC_PUBLIC) != 0) {
      return PUBLIC;
    }
    if ((access & ACC_PROTECTED) != 0) {
      return PROTECTED;
    }
    if ((access & ACC_PRIVATE) != 0) {
      return PRIVATE;
    }
    return PACKAGE;
  }

  /**
   * Replaces the visibility bits in JVM access flags, keeping every other flag.
   *
   * @param access the original access flags
   * @return the access flags with this visibility
   */
  public int applyTo(int access) {
    int cleared = access & ~VISIBILITY_MASK;
    return switch (this) {
      case PUBLIC -> cleared | ACC_PUBLIC;
      case PROTECTED -> cleared | ACC_PROTECTED;
      case PRIVATE -> cleared | ACC_PRIVATE;
      case PACKAGE -> cleared;
    };
  }

  /**
   * Tells whether this visibility is wider than another one.
   *
   * @param other the visibility to compare with
   * @return {@code true} if this visibility grants more access
   */
  public boolean isWiderThan(Visibility other) {
    return compareTo(other) > 0;
  }

  /**
   * Returns the wider of two visibilities.
   *
   * @param other the other visibility
   * @return the wider visibility
   */
  public Visibility max(Visibility other) {
    return isWiderThan(other) ? this : other;
  }

  /**
   * Parses a visibility written in an annotation: {@code package}, {@code protected} or {@code
   * public}, case-insensitive. {@code private} is not a valid target.
   *
   * @param value the annotation value
   * @return the visibility, or empty if the value is invalid
   */
  public static Optional<Visibility> parseTarget(String value) {
    return switch (value.toLowerCase(Locale.ROOT)) {
      case "package" -> Optional.of(PACKAGE);
      case "protected" -> Optional.of(PROTECTED);
      case "public" -> Optional.of(PUBLIC);
      default -> Optional.empty();
    };
  }

  /**
   * Returns the Java keyword, or {@code package-private} for {@link #PACKAGE}.
   *
   * @return the human-readable name
   */
  public String keyword() {
    return this == PACKAGE ? "package-private" : name().toLowerCase(Locale.ROOT);
  }
}
