/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.api;

/** Conflicts that can be accepted for a single declaration. */
public enum Conflict {
  /** A subclass overrides a method once it is opened, so dispatch changes in tests. */
  OVERRIDE,
  /** The opened element or its class carries an annotation of a known framework. */
  FRAMEWORK
}
