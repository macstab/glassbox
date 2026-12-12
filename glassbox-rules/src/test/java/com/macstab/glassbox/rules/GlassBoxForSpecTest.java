/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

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
    assertThat(spec.asGlassBoxSpec().accepts(ConflictKind.OVERRIDE)).isTrue();
    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void reportsInvalidAndUnsupportedValues() {
    GlassBoxForSpec spec =
        GlassBoxForSpec.parse(
            Map.of(
                "methods", List.of("(unclosed"),
                "visibility", "PRIVATE",
                "allow", List.of("SMELL"),
                "accept", List.of("OVERRIDE"),
                "mutable", List.of("retries"),
                "until", "2.0.0"),
            "decl",
            diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule)
        .containsExactlyInAnyOrder(
            RuleId.GB0103,
            RuleId.GB0103,
            RuleId.GB0105,
            RuleId.GB0103,
            RuleId.GB0110,
            RuleId.GB0103);
    assertThat(spec.methods()).isEmpty();
    assertThat(spec.visibility()).isEqualTo(Visibility.PUBLIC);
    assertThat(diagnostics.all())
        .extracting(Diagnostic::message)
        .contains(
            "mutable is not supported by @GlassBoxFor yet; remove it",
            "until is not supported by @GlassBoxFor yet; remove it");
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
        .containsExactly(RuleId.GB0104, RuleId.GB0110);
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
