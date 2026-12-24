/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.regex.PatternSyntaxException;

import org.junit.jupiter.api.Test;

class NamePatternTest {

  private static final PlaceholderContext CONTEXT =
      new PlaceholderContext(
          "com.acme.pricing",
          "RateKey",
          "PriceCalculator",
          "com.acme.pricing.PriceCalculator.RateKey",
          "cache",
          "pricing-core");

  @Test
  void matchesTheWholeInputOnly() {
    NamePattern pattern = NamePattern.of("Test");

    assertThat(pattern.matches("Test", CONTEXT)).isTrue();
    assertThat(pattern.matches("NotATestHelper", CONTEXT)).isFalse();
    assertThat(pattern.matches("TestHelper", CONTEXT)).isFalse();
  }

  @Test
  void replacesEveryPlaceholder() {
    assertThat(NamePattern.of("{class}Test").matches("RateKeyTest", CONTEXT)).isTrue();
    assertThat(NamePattern.of("{outer}(Test|IT)").matches("PriceCalculatorIT", CONTEXT)).isTrue();
    assertThat(NamePattern.of("{package}").matches("com.acme.pricing", CONTEXT)).isTrue();
    assertThat(
            NamePattern.of("{fqcn}").matches("com.acme.pricing.PriceCalculator.RateKey", CONTEXT))
        .isTrue();
    assertThat(NamePattern.of("{member}").matches("cache", CONTEXT)).isTrue();
    assertThat(NamePattern.of("{module}").matches("pricing-core", CONTEXT)).isTrue();
  }

  @Test
  void quotesPlaceholderValuesSoDotsAreNoWildcards() {
    NamePattern pattern = NamePattern.of("{package}");

    assertThat(pattern.matches("comXacmeXpricing", CONTEXT)).isFalse();
  }

  @Test
  void leavesRegexQuantifiersInBracesAlone() {
    NamePattern pattern = NamePattern.of("Case\\d{2}Test");

    assertThat(pattern.matches("Case42Test", CONTEXT)).isTrue();
    assertThat(pattern.matches("Case4Test", CONTEXT)).isFalse();
  }

  @Test
  void placeholderValueWithRegexCharactersIsLiteral() {
    PlaceholderContext context = new PlaceholderContext("p", "A$B", "A", "p.A.B", "m", "mod");

    assertThat(NamePattern.of("{class}Test").matches("A$BTest", context)).isTrue();
  }

  @Test
  void rejectsInvalidExpressions() {
    assertThatThrownBy(() -> NamePattern.of("(unclosed"))
        .isInstanceOf(PatternSyntaxException.class);
    assertThat(NamePattern.validate("(unclosed")).isPresent();
    assertThat(NamePattern.validate("{class}Test")).isEmpty();
  }

  @Test
  void compilesOncePerSubstitutedExpression() {
    NamePattern pattern = NamePattern.of("{class}Test");

    for (int i = 0; i < 100; i++) {
      assertThat(pattern.matches("RateKeyTest", CONTEXT)).isTrue();
    }

    assertThat(pattern.cachedExpressions()).isEqualTo(1);
  }

  @Test
  void keepsTheCacheBoundedWhenEveryCallHasAnotherContext() {
    NamePattern pattern = NamePattern.of("{class}Test");

    for (int i = 0; i < 1_000; i++) {
      PlaceholderContext context = new PlaceholderContext("p", "C" + i, "O", "p.O.C", "m", "mod");
      assertThat(pattern.matches("C" + i + "Test", context)).isTrue();
    }

    assertThat(pattern.cachedExpressions()).isBetween(1, 256);
  }

  @Test
  void aPatternThatValidatesNeverThrowsWhenAPlaceholderIsEmpty() {
    // {package} is empty for a class in the unnamed package, {module} without a module name.
    NamePattern pattern = NamePattern.of("{package}+");
    PlaceholderContext unnamedPackage = new PlaceholderContext("", "C", "C", "C", "m", "");

    assertThat(NamePattern.validate("{package}+")).isEmpty();
    assertThat(pattern.matches("x", unnamedPackage)).isFalse();
  }

  @Test
  void aQuantifierAfterAPlaceholderRepeatsTheWholeValue() {
    PlaceholderContext context = new PlaceholderContext("p", "Ab", "Ab", "p.Ab", "m", "mod");

    assertThat(NamePattern.of("{class}+").matches("AbAb", context)).isTrue();
    assertThat(NamePattern.of("{class}+").matches("Abb", context)).isFalse();
  }
}
