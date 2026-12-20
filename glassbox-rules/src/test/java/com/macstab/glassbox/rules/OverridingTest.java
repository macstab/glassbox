/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class OverridingTest {

  @ParameterizedTest(name = "{0} -> {1}, same package {2}: {3}")
  @CsvSource({
    // A private method was never overridden: any visibility a subtype can see creates an override.
    "PRIVATE,   PACKAGE,   true,  true",
    "PRIVATE,   PACKAGE,   false, false",
    "PRIVATE,   PROTECTED, false, true",
    // A package-private method was overridden in its package already, outside only once opened.
    "PACKAGE,   PUBLIC,    true,  false",
    "PACKAGE,   PUBLIC,    false, true",
    // Protected and public methods were overridable before.
    "PROTECTED, PUBLIC,    false, false",
    "PUBLIC,    PUBLIC,    false, false",
  })
  void anOverrideIsCreatedOnlyWhereThereWasNoneBefore(
      Visibility original, Visibility target, boolean samePackage, boolean created) {
    assertThat(Overriding.createdByOpening(original, target, samePackage)).isEqualTo(created);
  }
}
