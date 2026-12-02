/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

/** Kinds of elements in the neutral model. */
public enum ElementKind {
  /** A class. */
  CLASS,
  /** An interface. */
  INTERFACE,
  /** An annotation type. */
  ANNOTATION_TYPE,
  /** An enum. */
  ENUM,
  /** A record. */
  RECORD,
  /** A field, including record component fields and enum constants. */
  FIELD,
  /** A method. */
  METHOD,
  /** A constructor. */
  CONSTRUCTOR;

  /**
   * Tells whether this kind is a type.
   *
   * @return {@code true} for classes, interfaces, annotation types, enums and records
   */
  public boolean isType() {
    return this == CLASS
        || this == INTERFACE
        || this == ANNOTATION_TYPE
        || this == ENUM
        || this == RECORD;
  }

  /**
   * Tells whether this kind is an interface or an annotation type.
   *
   * @return {@code true} for interfaces and annotation types
   */
  public boolean isInterfaceLike() {
    return this == INTERFACE || this == ANNOTATION_TYPE;
  }
}
