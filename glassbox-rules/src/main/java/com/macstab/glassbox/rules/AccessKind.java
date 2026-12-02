/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Locale;
import java.util.Optional;

/** Kinds of access a test performs on an opened element. */
public enum AccessKind {
  /** Reading a field. */
  READ,
  /** Writing a field. */
  WRITE,
  /** Calling a method. */
  CALL,
  /** A method reference. */
  REFERENCE,
  /** Creating an instance. */
  NEW,
  /** Extending a type. */
  EXTEND;

  /**
   * Parses an access kind, case-insensitive.
   *
   * @param value the value, for example {@code read}
   * @return the access kind, or empty if invalid
   */
  public static Optional<AccessKind> parse(String value) {
    for (AccessKind kind : values()) {
      if (kind.name().equals(value.toUpperCase(Locale.ROOT))) {
        return Optional.of(kind);
      }
    }
    return Optional.empty();
  }
}
