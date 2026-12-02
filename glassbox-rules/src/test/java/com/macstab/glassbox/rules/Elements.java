/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Set;

/** Factory for test elements. */
final class Elements {

  private Elements() {}

  static ElementInfo method(String owner, String name, String descriptor, Visibility visibility) {
    return new ElementInfo(
        ElementKind.METHOD, owner, name, descriptor, visibility, ElementKind.CLASS, Set.of());
  }

  static ElementInfo field(String owner, String name, String descriptor, Visibility visibility) {
    return new ElementInfo(
        ElementKind.FIELD, owner, name, descriptor, visibility, ElementKind.CLASS, Set.of());
  }

  static ElementInfo type(
      ElementKind kind, String name, Visibility visibility, ElementKind enclosing) {
    return new ElementInfo(kind, name, Names.simpleName(name), "", visibility, enclosing, Set.of());
  }

  static ElementInfo member(
      ElementKind kind,
      String owner,
      String name,
      String descriptor,
      Visibility visibility,
      ElementKind ownerKind,
      ElementInfo.Flag... flags) {
    return new ElementInfo(kind, owner, name, descriptor, visibility, ownerKind, Set.of(flags));
  }
}
