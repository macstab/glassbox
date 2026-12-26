/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TestApiTest {

  @Test
  void theTypesOfTheApiPackageAreTheTestApi() {
    assertThat(TestApi.isTestApi("com.macstab.glassbox.api.GlassBoxFor")).isTrue();
    assertThat(TestApi.isTestApi("com.macstab.glassbox.api.GlassBoxFor.List")).isTrue();
    assertThat(TestApi.isTestApi("com.macstab.glassbox.api.Conflict")).isTrue();
  }

  @Test
  void theAnnotationsOfTheMainCodeAndOtherPackagesAreNot() {
    assertThat(TestApi.isTestApi("com.macstab.glassbox.GlassBox")).isFalse();
    assertThat(TestApi.isTestApi("com.macstab.glassbox.api")).isFalse();
    assertThat(TestApi.isTestApi("com.macstab.glassbox.apiary.Bee")).isFalse();
    assertThat(TestApi.isTestApi("com.acme.api.Thing")).isFalse();
  }

  @Test
  void theFindingNamesTheTypeAndSaysWhy() {
    assertThat(TestApi.format("com.macstab.glassbox.api.Conflict"))
        .isEqualTo(
            "[GB0212] com.macstab.glassbox.api.Conflict: is GlassBox's test API; use it in test"
                + " code only, main code ships with the product");
  }
}
