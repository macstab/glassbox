/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TestUsesTest {

  @Test
  void theLabelCountsTheUsesLikeTheVsCodeLens() {
    String message = "Opened for tests by @GlassBox";
    assertThat(TestUses.label(message, 0))
        .isEqualTo("Opened for tests by @GlassBox · 0 uses in tests");
    assertThat(TestUses.label(message, 1))
        .isEqualTo("Opened for tests by @GlassBox · 1 use in tests");
    assertThat(TestUses.label(message, 3))
        .isEqualTo("Opened for tests by @GlassBox · 3 uses in tests");
  }
}
