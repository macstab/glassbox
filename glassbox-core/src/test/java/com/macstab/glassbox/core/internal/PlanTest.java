/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** A type unsealed without any other change still touches its class file and package. */
class PlanTest {

  @Test
  void unsealAloneIsNotEmptyAndExportsItsPackage() {
    Plan plan = new Plan();

    plan.unseal("com/acme/Shape");

    assertThat(plan.isEmpty()).isFalse();
    assertThat(plan.packages()).containsExactly("com/acme");
  }
}
