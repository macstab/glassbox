/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class AccessDeciderTest {

  private static final ElementInfo CACHE =
      Elements.field(
          "com.acme.pricing.PriceCalculator", "cache", "Ljava/util/Map;", Visibility.PRIVATE);

  @Test
  void allowsEverythingWithoutRules() {
    assertThat(check("com.other.AnyTest", Map.of(), AccessKind.WRITE, Policy.defaults())).isTrue();
  }

  @Test
  void elementRulesRestrictToTheOwnTest() {
    Map<String, Object> raw = Map.of("testClasses", List.of("{class}(Test|IT)"));

    assertThat(
            check("com.acme.pricing.PriceCalculatorTest", raw, AccessKind.READ, Policy.defaults()))
        .isTrue();
    assertThat(check("com.acme.pricing.PriceCalculatorIT", raw, AccessKind.READ, Policy.defaults()))
        .isTrue();
    assertThat(check("com.acme.pricing.InvoiceTest", raw, AccessKind.READ, Policy.defaults()))
        .isFalse();
  }

  @Test
  void denyWinsOverAllow() {
    Map<String, Object> raw =
        Map.of("testPackages", List.of("{package}"), "denyTestClasses", List.of(".*Benchmark"));

    assertThat(check("com.acme.pricing.CacheBenchmark", raw, AccessKind.READ, Policy.defaults()))
        .isFalse();
    assertThat(check("com.acme.pricing.CacheTest", raw, AccessKind.READ, Policy.defaults()))
        .isTrue();
  }

  @Test
  void globalAndElementRulesApplyTogether() {
    Policy policy =
        Policy.builder()
            .access(
                new AccessRules(
                    PatternList.of(List.of("com\\.acme\\..*")),
                    PatternList.EMPTY,
                    PatternList.EMPTY,
                    PatternList.EMPTY))
            .build();
    Map<String, Object> raw = Map.of("testClasses", List.of(".*Test"));

    assertThat(check("com.acme.pricing.CacheTest", raw, AccessKind.READ, policy)).isTrue();
    assertThat(check("org.other.CacheTest", raw, AccessKind.READ, policy)).isFalse();
    assertThat(check("com.acme.pricing.CacheSpec", raw, AccessKind.READ, policy)).isFalse();
  }

  @Test
  void enforcesAccessKinds() {
    Map<String, Object> readOnly = Map.of("allow", List.of("read"));
    Map<String, Object> noWrite = Map.of("deny", List.of("write"));
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    assertThat(check("com.acme.T", readOnly, AccessKind.READ, Policy.defaults())).isTrue();
    assertThat(check("com.acme.T", readOnly, AccessKind.WRITE, Policy.defaults())).isFalse();
    assertThat(check("com.acme.T", noWrite, AccessKind.READ, Policy.defaults())).isTrue();
    GlassBoxSpec spec = GlassBoxSpec.parse(noWrite, CACHE, diagnostics);
    AccessDecider.check("com.acme.T", CACHE, spec, AccessKind.WRITE, diagnostics);
    assertThat(diagnostics.all())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0206);
          assertThat(d.element()).isEqualTo("com.acme.pricing.PriceCalculator.cache");
          assertThat(d.message()).contains("write access from com.acme.T");
        });
  }

  private static boolean check(
      String testClass, Map<String, ?> raw, AccessKind kind, Policy policy) {
    Diagnostics diagnostics = new Diagnostics(policy);
    GlassBoxSpec spec = GlassBoxSpec.parse(raw, CACHE, diagnostics);
    return AccessDecider.check(testClass, CACHE, spec, kind, diagnostics);
  }
}
