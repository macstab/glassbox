/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.api;

/** Risk level of an opened element, for governance rules and reports. */
public enum Risk {
  /** Not rated. */
  UNRATED,
  /** Low risk. */
  LOW,
  /** Medium risk. */
  MEDIUM,
  /** High risk. */
  HIGH,
  /** Critical risk. */
  CRITICAL
}
