/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class VisibilityTest {

  @ParameterizedTest
  @CsvSource({
    "1, PUBLIC",
    "4, PROTECTED",
    "2, PRIVATE",
    "0, PACKAGE",
    // ACC_PUBLIC wins when several visibility bits are set, which never happens in practice.
    "5, PUBLIC"
  })
  void readsVisibilityFromAccessFlags(int access, Visibility expected) {
    assertThat(Visibility.ofAccess(access)).isEqualTo(expected);
  }

  @ParameterizedTest
  @EnumSource(Visibility.class)
  void applyToReplacesOnlyTheVisibilityBits(Visibility visibility) {
    int withExtraFlags = 0x0400; // ACC_SYNTHETIC, must survive
    int result = visibility.applyTo(withExtraFlags | Visibility.PUBLIC.applyTo(0));

    assertThat(Visibility.ofAccess(result)).isEqualTo(visibility);
    assertThat(result & 0x0400).isEqualTo(0x0400);
  }

  @Test
  void ordersFromPrivateToPublic() {
    assertThat(Visibility.PACKAGE.isWiderThan(Visibility.PRIVATE)).isTrue();
    assertThat(Visibility.PROTECTED.isWiderThan(Visibility.PACKAGE)).isTrue();
    assertThat(Visibility.PUBLIC.isWiderThan(Visibility.PROTECTED)).isTrue();
    assertThat(Visibility.PRIVATE.isWiderThan(Visibility.PUBLIC)).isFalse();
    assertThat(Visibility.PUBLIC.isWiderThan(Visibility.PUBLIC)).isFalse();
  }

  @Test
  void maxReturnsTheWiderVisibility() {
    assertThat(Visibility.PACKAGE.max(Visibility.PUBLIC)).isEqualTo(Visibility.PUBLIC);
    assertThat(Visibility.PUBLIC.max(Visibility.PACKAGE)).isEqualTo(Visibility.PUBLIC);
    assertThat(Visibility.PRIVATE.max(Visibility.PRIVATE)).isEqualTo(Visibility.PRIVATE);
  }

  @ParameterizedTest
  @CsvSource({"package, PACKAGE", "PROTECTED, PROTECTED", "Public, PUBLIC"})
  void parsesValidTargetsCaseInsensitively(String text, Visibility expected) {
    assertThat(Visibility.parseTarget(text)).contains(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"private", "nonsense", ""})
  void rejectsInvalidTargets(String text) {
    assertThat(Visibility.parseTarget(text)).isEmpty();
  }

  @Test
  void keywordIsPackagePrivateOnlyForPackage() {
    assertThat(Visibility.PACKAGE.keyword()).isEqualTo("package-private");
    assertThat(Visibility.PUBLIC.keyword()).isEqualTo("public");
    assertThat(Visibility.PROTECTED.keyword()).isEqualTo("protected");
    assertThat(Visibility.PRIVATE.keyword()).isEqualTo("private");
  }
}
