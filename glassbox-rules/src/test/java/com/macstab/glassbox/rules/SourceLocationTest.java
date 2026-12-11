/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class SourceLocationTest {

  @Test
  void formatsLikeJavacWithTheLineOnlyWhenItIsKnown() {
    assertThat(new SourceLocation("/src/com/acme/Calc.java", 12))
        .hasToString("/src/com/acme/Calc.java:12");
    assertThat(new SourceLocation("/src/com/acme/Calc.java", 0))
        .hasToString("/src/com/acme/Calc.java");
  }

  @Test
  void aNegativeLineIsRejected() {
    assertThatThrownBy(() -> new SourceLocation("/src/Calc.java", -1))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("line must not be negative: -1");
  }

  @Test
  void aMissingFileIsRejected() {
    assertThatThrownBy(() -> new SourceLocation(null, 1))
        .isInstanceOf(NullPointerException.class)
        .hasMessage("file");
  }
}
