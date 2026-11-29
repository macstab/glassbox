/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * An element whose access was widened for the tests, with everything the javac plugin needs to
 * check accesses to it while the tests compile.
 *
 * @param element the element as it is in the original class file; its visibility is the original
 *     visibility
 * @param target the visibility in the opened class file
 * @param origin which annotation requested the change
 * @param access the element-level access rules of a {@code @GlassBox}; unrestricted for {@code
 *     GlassBoxFor}
 * @param allow the access kinds allowed by a {@code @GlassBox}, empty for all
 * @param deny the access kinds denied by a {@code @GlassBox}
 * @param grants the test classes that declared {@code @GlassBoxFor} for this element; empty for
 *     {@code @GlassBox}
 * @param accept the conflicts the declarations accept
 */
public record OpenedElement(
    ElementInfo element,
    Visibility target,
    Origin origin,
    AccessRules access,
    Set<AccessKind> allow,
    Set<AccessKind> deny,
    List<Grant> grants,
    Set<ConflictKind> accept) {

  /** Which annotation opened an element. */
  public enum Origin {
    /** {@code @GlassBox} in the main code. */
    GLASSBOX,
    /** {@code @GlassBoxFor} in test code. */
    GLASSBOX_FOR
  }

  /**
   * One test class that declared {@code @GlassBoxFor} for an element. The test class, its nested
   * classes and its subclasses may use the element.
   *
   * @param testClass the binary name of the declaring test class
   * @param allow the access kinds allowed by the declaration, empty for all
   * @param deny the access kinds denied by the declaration
   */
  public record Grant(String testClass, Set<AccessKind> allow, Set<AccessKind> deny) {

    /**
     * Creates a grant, copying the sets.
     *
     * @param testClass the declaring test class
     * @param allow the allowed access kinds
     * @param deny the denied access kinds
     */
    public Grant {
      Objects.requireNonNull(testClass, "testClass");
      allow = copy(allow);
      deny = copy(deny);
    }

    /**
     * Tells whether this declaration allows an access kind. Deny wins over allow.
     *
     * @param kind the access kind
     * @return {@code true} if allowed
     */
    public boolean allows(AccessKind kind) {
      return !deny.contains(kind) && (allow.isEmpty() || allow.contains(kind));
    }
  }

  /**
   * Creates an opened element, copying the collections.
   *
   * @param element the original element
   * @param target the new visibility
   * @param origin the requesting annotation
   * @param access the element-level access rules
   * @param allow the allowed access kinds
   * @param deny the denied access kinds
   * @param grants the declaring test classes
   * @param accept the accepted conflicts
   */
  public OpenedElement {
    Objects.requireNonNull(element, "element");
    Objects.requireNonNull(target, "target");
    Objects.requireNonNull(origin, "origin");
    Objects.requireNonNull(access, "access");
    allow = copy(allow);
    deny = copy(deny);
    grants = List.copyOf(grants);
    accept = accept.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(accept));
  }

  /**
   * Describes an element opened by {@code @GlassBox}.
   *
   * @param element the original element
   * @param target the new visibility
   * @param spec the declaration
   * @return the opened element
   */
  public static OpenedElement glassBox(ElementInfo element, Visibility target, GlassBoxSpec spec) {
    return new OpenedElement(
        element,
        target,
        Origin.GLASSBOX,
        spec.access(),
        spec.allow(),
        spec.deny(),
        List.of(),
        spec.accept());
  }

  /**
   * Describes an element opened by {@code @GlassBoxFor}.
   *
   * @param element the original element
   * @param target the new visibility
   * @param grants the declaring test classes
   * @param accept the conflicts all declarations accept
   * @return the opened element
   */
  public static OpenedElement glassBoxFor(
      ElementInfo element, Visibility target, List<Grant> grants, Set<ConflictKind> accept) {
    return new OpenedElement(
        element,
        target,
        Origin.GLASSBOX_FOR,
        AccessRules.UNRESTRICTED,
        Set.of(),
        Set.of(),
        grants,
        accept);
  }

  private static Set<AccessKind> copy(Set<AccessKind> kinds) {
    return kinds.isEmpty() ? Set.of() : Set.copyOf(EnumSet.copyOf(kinds));
  }
}
