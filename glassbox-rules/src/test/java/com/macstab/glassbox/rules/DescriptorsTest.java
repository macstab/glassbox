/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DescriptorsTest {

  @Test
  void convertsFieldTypes() {
    assertThat(Descriptors.toJavaType("I")).isEqualTo("int");
    assertThat(Descriptors.toJavaType("[C")).isEqualTo("char[]");
    assertThat(Descriptors.toJavaType("[[Ljava/lang/String;")).isEqualTo("java.lang.String[][]");
    assertThat(Descriptors.toJavaType("Lcom/acme/Outer$Inner;")).isEqualTo("com.acme.Outer.Inner");
  }

  @Test
  void convertsParameterLists() {
    assertThat(Descriptors.toJavaParameters("()V")).isEmpty();
    assertThat(Descriptors.toJavaParameters("(Ljava/math/BigDecimal;IJ[B)Ljava/lang/Object;"))
        .isEqualTo("java.math.BigDecimal, int, long, byte[]");
  }

  @Test
  void rejectsMalformedDescriptors() {
    assertThatThrownBy(() -> Descriptors.toJavaType("Ljava/lang/String"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Descriptors.toJavaType("II"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Descriptors.toJavaParameters("(I"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Descriptors.toJavaParameters("I)V"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Descriptors.toJavaType(""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Descriptors.toJavaParameters(""))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Descriptors.toJavaType("X"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
