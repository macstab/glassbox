/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TaskNamesTest {

  @Test
  void theFirstLetterOfASourceSetNameIsCapitalized() {
    assertThat(TaskNames.capitalize("integrationTest")).isEqualTo("IntegrationTest");
    assertThat(TaskNames.capitalize("Test")).isEqualTo("Test");
  }

  @Test
  void anEmptyNameStaysEmpty() {
    assertThat(TaskNames.capitalize("")).isEmpty();
  }
}
