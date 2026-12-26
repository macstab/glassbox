/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class GlassBoxForSpecTest {

  private final Diagnostics diagnostics = new Diagnostics(Policy.defaults());

  @Test
  void defaultsSelectAllMembersPublicly() {
    GlassBoxForSpec spec = GlassBoxForSpec.parse(Map.of("reason", "why"), "decl", diagnostics);

    assertThat(spec.selectsAll()).isTrue();
    assertThat(spec.visibility()).isEqualTo(Visibility.PUBLIC);
    assertThat(spec.inherited()).isFalse();
    assertThat(spec.allow()).isEmpty();
    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void readsAllSupportedAttributes() {
    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(
            Map.of(
                "methods", List.of("reset.*", "ping"),
                "fields", "retries",
                "constructors", List.of("\\(\\)"),
                "types", List.of("Session"),
                "inherited", true,
                "visibility", "PACKAGE",
                "allow", List.of("READ", "CALL"),
                "deny", List.of("WRITE"),
                "reason", "retry logic",
                "accept", List.of("OVERRIDE")),
            "decl",
            diagnostics);

    assertThat(spec.methods()).extracting(Pattern::pattern).containsExactly("reset.*", "ping");
    assertThat(spec.fields()).extracting(Pattern::pattern).containsExactly("retries");
    assertThat(spec.constructors()).extracting(Pattern::pattern).containsExactly("\\(\\)");
    assertThat(spec.types()).extracting(Pattern::pattern).containsExactly("Session");
    assertThat(spec.selectsAll()).isFalse();
    assertThat(spec.inherited()).isTrue();
    assertThat(spec.visibility()).isEqualTo(Visibility.PACKAGE);
    assertThat(spec.allow()).containsExactlyInAnyOrder(AccessKind.READ, AccessKind.CALL);
    assertThat(spec.deny()).containsExactly(AccessKind.WRITE);
    assertThat(spec.accept()).containsExactly(ConflictKind.OVERRIDE);
    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void reportsInvalidValues() {
    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(
            Map.of(
                "methods", List.of("(unclosed"),
                "visibility", "PRIVATE",
                "allow", List.of("SMELL"),
                "accept", List.of("OVERRIDE")),
            "decl",
            diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule)
        .containsExactlyInAnyOrder(RuleId.GB0103, RuleId.GB0103, RuleId.GB0105, RuleId.GB0110);
  }

  @Test
  void aPatternThatStandsForAnInvalidOneIsRecognized() {
    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(
            Map.of("methods", List.of("(unclosed", "reset"), "reason", "why"), "decl", diagnostics);

    assertThat(spec.methods()).extracting(GlassBoxForSpec::isInvalid).containsExactly(true, false);
  }

  private static Diagnostics lowered() {
    return new Diagnostics(
        Policy.builder()
            .severity(RuleId.GB0103, Severity.WARN)
            .severity(RuleId.GB0105, Severity.WARN)
            .build());
  }

  @ParameterizedTest
  @ValueSource(strings = {"methods", "fields", "constructors", "types"})
  void anInvalidPatternOpensNothingEvenIfItsRuleIsLowered(String attribute) {
    Diagnostics lowered = lowered();

    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(Map.of(attribute, "reset(.*", "reason", "why"), "decl", lowered);

    assertThat(lowered.all()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0105);
    assertThat(spec.selectsAll()).isFalse();
    List<Pattern> patterns =
        switch (attribute) {
          case "methods" -> spec.methods();
          case "fields" -> spec.fields();
          case "constructors" -> spec.constructors();
          default -> spec.types();
        };
    assertThat(patterns).isNotEmpty().noneMatch(pattern -> pattern.matcher("reset").matches());
    assertThat(patterns).noneMatch(pattern -> pattern.matcher("").matches());
  }

  @Test
  void aValidPatternBesideAnInvalidOneStaysNarrow() {
    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(
            Map.of("methods", List.of("reset", "bad(.*"), "reason", "why"), "decl", lowered());

    assertThat(spec.methods()).anyMatch(pattern -> pattern.matcher("reset").matches());
    assertThat(spec.methods()).noneMatch(pattern -> pattern.matcher("other").matches());
  }

  @Test
  void anInvalidVisibilityDoesNotWidenEvenIfItsRuleIsLowered() {
    Diagnostics lowered = lowered();

    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(Map.of("visibility", "PRIVATE", "reason", "why"), "decl", lowered);

    assertThat(lowered.all()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0103);
    assertThat(spec.visibility()).isEqualTo(Visibility.PACKAGE);
  }

  @Test
  void anInvalidAllowAllowsNothingEvenIfItsRuleIsLowered() {
    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(Map.of("allow", "raed", "reason", "why"), "decl", lowered());

    assertThat(spec.deny()).containsExactlyInAnyOrder(AccessKind.values());
  }

  @Test
  void anInvalidDenyDeniesEverythingEvenIfItsRuleIsLowered() {
    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(Map.of("deny", "wirte", "reason", "why"), "decl", lowered());

    assertThat(spec.deny()).containsExactlyInAnyOrder(AccessKind.values());
  }

  @Test
  void aValidAllowBesideAnInvalidOneStaysNarrow() {
    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(
            Map.of("allow", List.of("READ", "raed"), "reason", "why"), "decl", lowered());

    assertThat(spec.allow()).containsExactly(AccessKind.READ);
    assertThat(spec.deny()).isEmpty();
  }

  @Test
  void ignoresAttributesTheAnnotationDoesNotDeclare() {
    GlassBoxForSpec.parse(
        Map.of("reason", "why", "mutable", List.of("retries"), "until", "2.0.0", "unwrap", false),
        "decl",
        diagnostics);

    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void theProjectCanForbidAcceptingConflicts() {
    Diagnostics strict = new Diagnostics(Policy.builder().allowAccept(false).build());

    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(
            Map.of("accept", List.of("OVERRIDE"), "reason", "why"), "decl", strict);

    assertThat(spec.accept()).isEmpty();
    assertThat(strict.all()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0104);
  }

  @Test
  void acceptWithoutReasonAndForbiddenReportsThePolicyAndTheMissingReason() {
    Diagnostics strict = new Diagnostics(Policy.builder().allowAccept(false).build());

    GlassBoxForSpec.parse(Map.of("accept", List.of("OVERRIDE")), "decl", strict);

    assertThat(strict.all())
        .extracting(Diagnostic::rule)
        .containsExactly(RuleId.GB0104, RuleId.GB0112);
  }

  @Test
  void aReasonMissingForAcceptIsReportedOnce() {
    Diagnostics strict =
        new Diagnostics(Policy.builder().requiredAttributes(List.of("value", "until")).build());

    GlassBoxForSpec.parse(Map.of("accept", List.of("OVERRIDE")), "decl", strict);

    // @GlassBoxFor has no until yet; the reason is the only thing required there.
    assertThat(strict.all())
        .extracting(Diagnostic::rule, Diagnostic::message)
        .containsExactly(tuple(RuleId.GB0110, "accept requires a reason; add reason = \"...\""));
  }

  @Test
  void theMissingReasonCanBeDowngradedToAWarning() {
    Diagnostics lenient =
        new Diagnostics(Policy.builder().severity(RuleId.GB0112, Severity.WARN).build());

    GlassBoxForSpec.parse(Map.of(), "decl", lenient);

    assertThat(lenient.all())
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .containsExactly(tuple(RuleId.GB0112, Severity.WARN));
  }

  @Test
  void aReasonIsAlwaysRequired() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    GlassBoxForSpec.parse(Map.of("methods", List.of("reset")), "missing", diagnostics);
    GlassBoxForSpec.parse(Map.of("reason", "  "), "blank", diagnostics);
    GlassBoxForSpec.parse(Map.of("reason", "why"), "given", diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule, Diagnostic::element, Diagnostic::message)
        .containsExactly(
            tuple(
                RuleId.GB0112,
                "missing",
                "a reason is required: add reason = \"why the test needs this\""),
            tuple(
                RuleId.GB0112,
                "blank",
                "a reason is required: add reason = \"why the test needs this\""));
  }

  @Test
  void declarationsRoundTripThroughJson() {
    List<Declaration> declarations =
        List.of(
            new Declaration(
                "com.acme.ClientTest",
                "com.acme.sdk.Client",
                Map.of("methods", List.of("reset"), "inherited", true, "visibility", "PACKAGE"),
                "com/acme/ClientTest.java",
                12),
            new Declaration(
                "com.acme.ClientTest$Nested",
                "com.acme.sdk.Client$Session",
                Map.of(),
                "com/acme/ClientTest.java",
                30));

    List<Declaration> read = Declaration.fromJson(Declaration.toJson(declarations));

    assertThat(read).isEqualTo(declarations);
    assertThat(read.get(0).location()).isEqualTo("com/acme/ClientTest.java:12");
    assertThat(Set.copyOf(read)).hasSize(2);
  }
}
