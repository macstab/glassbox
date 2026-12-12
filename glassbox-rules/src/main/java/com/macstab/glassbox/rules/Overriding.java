/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

/** When opening a method lets a same-signature method of a subtype take over its calls. */
public final class Overriding {

  private Overriding() {}

  /**
   * Tells whether a method that did not override before the opening overrides after it (JVMS
   * §5.4.5): private methods are never overridden, package-private ones only inside their package.
   *
   * @param original the visibility of the method before the opening
   * @param target the visibility it is opened to
   * @param samePackage whether the overriding type is in the package of the method's owner
   * @return {@code true} if the opening creates an override
   */
  public static boolean createdByOpening(
      Visibility original, Visibility target, boolean samePackage) {
    boolean before =
        original == Visibility.PUBLIC
            || original == Visibility.PROTECTED
            || (original == Visibility.PACKAGE && samePackage);
    boolean after = target != Visibility.PACKAGE || samePackage;
    return after && !before;
  }
}
