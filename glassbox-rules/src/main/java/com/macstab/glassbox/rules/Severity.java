/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

/** Severity of a rule. {@link #NONE} disables the rule. */
public enum Severity {
  /** The rule is disabled. */
  NONE,
  /** Reported for information only. */
  INFO,
  /** Reported as a warning. */
  WARN,
  /** Fails the build. */
  ERROR
}
