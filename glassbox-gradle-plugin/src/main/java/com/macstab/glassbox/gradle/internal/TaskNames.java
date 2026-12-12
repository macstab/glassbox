/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

/** The names of the tasks registered per source set. */
final class TaskNames {

  private TaskNames() {}

  /**
   * Capitalizes a source-set name for use in a task name, for example {@code integrationTest} to
   * {@code IntegrationTest}.
   */
  static String capitalize(String value) {
    return value.isEmpty() ? value : Character.toUpperCase(value.charAt(0)) + value.substring(1);
  }
}
