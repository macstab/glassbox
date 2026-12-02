/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.api;

/** How far an opened member is widened. Opening only goes up. */
public enum Visibility {
  /** Package-private: tests in the same package. */
  PACKAGE,
  /** {@code protected}: tests in the same package or in a subclass. */
  PROTECTED,
  /** {@code public}: every test, subject to the access rules. */
  PUBLIC
}
