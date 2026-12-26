/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GlassBoxSpecTest {

  private static final ElementInfo ELEMENT =
      Elements.method("com.acme.Calc", "apply", "()V", Visibility.PRIVATE);

  @Test
  void usesAnnotationDefaults() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    GlassBoxSpec spec = GlassBoxSpec.parse(Map.of(), ELEMENT, diagnostics);

    assertThat(spec.visibility()).isEqualTo(Visibility.PUBLIC);
    assertThat(spec.reason()).isEmpty();
    assertThat(spec.selectsMembers()).isFalse();
    assertThat(spec.unseal()).isFalse();
    assertThat(spec.access()).isEqualTo(AccessRules.UNRESTRICTED);
    assertThat(spec.until()).isEmpty();
    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void parsesAllAttributes() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    Map<String, Object> raw =
        Map.of(
            "value",
            "reason",
            "visibility",
            "package",
            "fields",
            true,
            "testClasses",
            List.of("{class}Test"),
            "allow",
            List.of("read", "CALL"),
            "deny",
            List.of("write"),
            "until",
            "2.0.0",
            "accept",
            List.of("override"),
            "unseal",
            true);

    GlassBoxSpec spec = GlassBoxSpec.parse(raw, ELEMENT, diagnostics);

    assertThat(spec.reason()).isEqualTo("reason");
    assertThat(spec.visibility()).isEqualTo(Visibility.PACKAGE);
    assertThat(spec.selects(ElementKind.FIELD)).isTrue();
    assertThat(spec.selects(ElementKind.METHOD)).isFalse();
    assertThat(spec.unseal()).isTrue();
    assertThat(spec.access().testClasses().templates()).containsExactly("{class}Test");
    assertThat(spec.allow()).containsExactlyInAnyOrder(AccessKind.READ, AccessKind.CALL);
    assertThat(spec.deny()).containsExactly(AccessKind.WRITE);
    assertThat(spec.until()).contains(Version.parse("2.0.0").orElseThrow());
    assertThat(spec.accepts(ConflictKind.OVERRIDE)).isTrue();
    assertThat(diagnostics.all()).isEmpty();
  }

  /** The accepted form semantics.md documents: numeric segments, missing ones count as 0. */
  @ParameterizedTest
  @ValueSource(strings = {"2", "2.0", "1.2.3.4", "01.2.3", "1.4.2-rc.1+build.7"})
  void untilAcceptsTheDocumentedForms(String until) {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    GlassBoxSpec spec = GlassBoxSpec.parse(Map.of("until", until), ELEMENT, diagnostics);

    assertThat(spec.until()).isPresent();
    assertThat(diagnostics.all()).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"2.0,1", "1..0", "2.0.0-rc_1", "2.0.0-rc..1", "6.4.0.Final"})
  void untilRejectsWhatSemanticsMdNamesAsInvalid(String until) {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    GlassBoxSpec.parse(Map.of("until", until), ELEMENT, diagnostics);

    assertThat(diagnostics.all()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0103);
  }

  @Test
  void reportsEveryInvalidValue() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    Map<String, Object> raw =
        Map.of(
            "visibility", "private",
            "testPackages", List.of("(broken"),
            "allow", List.of("peek"),
            "until", "soon",
            "accept", List.of("everything"));

    GlassBoxSpec spec = GlassBoxSpec.parse(raw, ELEMENT, diagnostics);

    assertThat(spec.visibility()).isEqualTo(Visibility.PACKAGE);
    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule)
        .containsExactlyInAnyOrder(
            RuleId.GB0103, RuleId.GB0105, RuleId.GB0103, RuleId.GB0103, RuleId.GB0103);
    assertThat(diagnostics.hasErrors()).isTrue();
  }

  @Test
  void anOpeningRequestedFromOutsideSelectsNothingAndKeepsWhatTheAnalysesRead() {
    GlassBoxSpec spec =
        GlassBoxSpec.forOpening(
            "why",
            Visibility.PACKAGE,
            Set.of(AccessKind.CALL),
            Set.of(),
            Set.of(ConflictKind.OVERRIDE));

    assertThat(spec.selectsMembers()).isFalse();
    assertThat(spec.visibility()).isEqualTo(Visibility.PACKAGE);
    assertThat(spec.access()).isEqualTo(AccessRules.UNRESTRICTED);
    assertThat(spec.allow()).containsExactly(AccessKind.CALL);
    assertThat(spec.accepts(ConflictKind.OVERRIDE)).isTrue();
  }

  @Test
  void aForbiddenAcceptIsReportedAndDroppedEvenIfItsRuleIsLowered() {
    Diagnostics diagnostics =
        new Diagnostics(
            Policy.builder().allowAccept(false).severity(RuleId.GB0104, Severity.INFO).build());

    GlassBoxSpec spec =
        GlassBoxSpec.parse(
            Map.of("value", "why", "accept", List.of("override")), ELEMENT, diagnostics);

    assertThat(spec.accept()).isEmpty();
    assertThat(spec.accepts(ConflictKind.OVERRIDE)).isFalse();
    assertThat(diagnostics.all()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0104);
  }

  private static Diagnostics lowered() {
    return new Diagnostics(
        Policy.builder()
            .severity(RuleId.GB0103, Severity.WARN)
            .severity(RuleId.GB0105, Severity.WARN)
            .build());
  }

  private static final PlaceholderContext CONTEXT =
      new PlaceholderContext("com.acme", "Calc", "Calc", "com.acme.Calc", "apply", "");

  @ParameterizedTest
  @ValueSource(strings = {"testPackages", "testClasses"})
  void anInvalidAllowPatternAllowsNoTestClassEvenIfItsRuleIsLowered(String attribute) {
    GlassBoxSpec spec =
        GlassBoxSpec.parse(Map.of("value", "why", attribute, "Calc(Test"), ELEMENT, lowered());

    assertThat(spec.access().allows("com.acme.CalcTest", CONTEXT)).isFalse();
    assertThat(spec.access().allows("com.x.OtherTest", CONTEXT)).isFalse();
  }

  @ParameterizedTest
  @ValueSource(strings = {"denyTestPackages", "denyTestClasses"})
  void anInvalidDenyPatternDeniesEveryTestClassEvenIfItsRuleIsLowered(String attribute) {
    GlassBoxSpec spec =
        GlassBoxSpec.parse(Map.of("value", "why", attribute, "Calc(Test"), ELEMENT, lowered());

    assertThat(spec.access().allows("com.acme.CalcTest", CONTEXT)).isFalse();
  }

  @Test
  void aValidTestClassPatternBesideAnInvalidOneStaysNarrow() {
    GlassBoxSpec spec =
        GlassBoxSpec.parse(
            Map.of("value", "why", "testClasses", List.of("CalcTest", "Calc(Test")),
            ELEMENT,
            lowered());

    assertThat(spec.access().allows("com.acme.CalcTest", CONTEXT)).isTrue();
    assertThat(spec.access().allows("com.x.OtherTest", CONTEXT)).isFalse();
  }

  @Test
  void anInvalidVisibilityDoesNotWidenEvenIfItsRuleIsLowered() {
    GlassBoxSpec spec =
        GlassBoxSpec.parse(Map.of("value", "why", "visibility", "private"), ELEMENT, lowered());

    assertThat(spec.visibility()).isEqualTo(Visibility.PACKAGE);
  }

  @Test
  void anInvalidAllowAllowsNothingEvenIfItsRuleIsLowered() {
    GlassBoxSpec spec =
        GlassBoxSpec.parse(Map.of("value", "why", "allow", "raed"), ELEMENT, lowered());

    assertThat(spec.deny()).containsExactlyInAnyOrder(AccessKind.values());
  }

  @Test
  void anInvalidDenyDeniesEverythingEvenIfItsRuleIsLowered() {
    GlassBoxSpec spec =
        GlassBoxSpec.parse(Map.of("value", "why", "deny", "wirte"), ELEMENT, lowered());

    assertThat(spec.deny()).containsExactlyInAnyOrder(AccessKind.values());
  }

  @Test
  void aValidAllowBesideAnInvalidOneStaysNarrow() {
    GlassBoxSpec spec =
        GlassBoxSpec.parse(
            Map.of("value", "why", "allow", List.of("read", "raed")), ELEMENT, lowered());

    assertThat(spec.allow()).containsExactly(AccessKind.READ);
    assertThat(spec.deny()).isEmpty();
  }
}
