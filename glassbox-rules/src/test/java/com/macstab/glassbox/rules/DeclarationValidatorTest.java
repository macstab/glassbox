/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static com.macstab.glassbox.rules.Elements.field;
import static com.macstab.glassbox.rules.Elements.member;
import static com.macstab.glassbox.rules.Elements.method;
import static com.macstab.glassbox.rules.Elements.type;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class DeclarationValidatorTest {

  private static final ElementInfo PRIVATE_METHOD =
      method("com.acme.Calc", "apply", "(I)I", Visibility.PRIVATE);

  @Test
  void acceptsAPrivateMethod() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    boolean openable = validate(PRIVATE_METHOD, Map.of(), diagnostics);

    assertThat(openable).isTrue();
    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void acceptsInterfacesAnnotationTypesAndTheirMembers() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    ElementInfo iface = type(ElementKind.INTERFACE, "com.acme.Port", Visibility.PACKAGE, null);
    ElementInfo ifaceMethod =
        member(
            ElementKind.METHOD,
            "com.acme.Port",
            "helper",
            "()V",
            Visibility.PRIVATE,
            ElementKind.INTERFACE);

    ElementInfo annotation =
        type(ElementKind.ANNOTATION_TYPE, "com.acme.Marker", Visibility.PACKAGE, null);

    assertThat(validate(iface, Map.of(), diagnostics)).isTrue();
    assertThat(validate(ifaceMethod, Map.of(), diagnostics)).isTrue();
    assertThat(validate(annotation, Map.of(), diagnostics)).isTrue();
    assertThat(rules(diagnostics)).isEmpty();
  }

  @Test
  void rejectsEnumConstructorsAndLocalClasses() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    ElementInfo enumConstructor =
        member(
            ElementKind.CONSTRUCTOR,
            "com.acme.Color",
            "<init>",
            "(Ljava/lang/String;I)V",
            Visibility.PRIVATE,
            ElementKind.ENUM);
    ElementInfo local =
        member(
            ElementKind.CLASS,
            "com.acme.Calc$1Local",
            "Local",
            "",
            Visibility.PACKAGE,
            ElementKind.CLASS,
            ElementInfo.Flag.LOCAL_OR_ANONYMOUS);

    assertThat(validate(enumConstructor, Map.of(), diagnostics)).isFalse();
    assertThat(validate(local, Map.of(), diagnostics)).isFalse();
    assertThat(diagnostics.all())
        .extracting(Diagnostic::message)
        .anySatisfy(message -> assertThat(message).contains("enum constructors"))
        .anySatisfy(message -> assertThat(message).contains("local and anonymous"));
  }

  @Test
  void warnsWhenAlreadyVisible() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    ElementInfo publicMethod = method("com.acme.Calc", "apply", "(I)I", Visibility.PUBLIC);

    assertThat(validate(publicMethod, Map.of(), diagnostics)).isTrue();
    assertThat(diagnostics.all())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0102);
          assertThat(d.severity()).isEqualTo(Severity.WARN);
        });
  }

  @Test
  void doesNotWarnForRecordAccessorsOrTypesThatSelectMembers() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    ElementInfo accessor =
        member(
            ElementKind.METHOD,
            "com.acme.Rate",
            "value",
            "()I",
            Visibility.PUBLIC,
            ElementKind.RECORD,
            ElementInfo.Flag.RECORD_ACCESSOR);
    ElementInfo publicType = type(ElementKind.CLASS, "com.acme.Calc", Visibility.PUBLIC, null);

    validate(accessor, Map.of(), diagnostics);
    validate(publicType, Map.of("all", true), diagnostics);

    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void doesNotWarnWhenUnsealingAnAlreadyPublicType() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    ElementInfo publicType = type(ElementKind.CLASS, "com.acme.Shape", Visibility.PUBLIC, null);
    ElementInfo publicInterface =
        type(ElementKind.INTERFACE, "com.acme.Event", Visibility.PUBLIC, null);

    validate(publicType, Map.of("unseal", true), diagnostics);
    validate(publicInterface, Map.of("unseal", true), diagnostics);

    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void reportsUnsealOnAMember() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    validate(PRIVATE_METHOD, Map.of("unseal", true), diagnostics);

    assertThat(rules(diagnostics)).containsExactly(RuleId.GB0104);
  }

  @Test
  void rejectsProtectedTopLevelTypes() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());
    ElementInfo topLevel = type(ElementKind.CLASS, "com.acme.Calc", Visibility.PACKAGE, null);

    assertThat(validate(topLevel, Map.of("visibility", "protected"), diagnostics)).isFalse();
    assertThat(rules(diagnostics)).containsExactly(RuleId.GB0103);
  }

  @Test
  void reportsMemberSelectorsOnMembers() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    validate(PRIVATE_METHOD, Map.of("all", true), diagnostics);

    assertThat(rules(diagnostics)).containsExactly(RuleId.GB0104);
  }

  @Test
  void acceptRequiresAReasonAndAPolicyThatAllowsIt() {
    Diagnostics withoutReason = new Diagnostics(Policy.defaults());
    validateAsWritten(PRIVATE_METHOD, Map.of("accept", List.of("override")), withoutReason);

    Diagnostics forbidden = new Diagnostics(Policy.builder().allowAccept(false).build());
    validate(PRIVATE_METHOD, Map.of("value", "why", "accept", List.of("override")), forbidden);

    assertThat(rules(withoutReason)).containsExactly(RuleId.GB0110);
    assertThat(rules(forbidden)).containsExactly(RuleId.GB0104);
  }

  @Test
  void acceptWithAReasonIsValid() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    boolean openable =
        validateAsWritten(
            PRIVATE_METHOD, Map.of("value", "why", "accept", List.of("override")), diagnostics);

    assertThat(openable).isTrue();
    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void forbiddenAcceptWithoutReasonReportsThePolicyAndTheMissingReason() {
    Diagnostics forbidden = new Diagnostics(Policy.builder().allowAccept(false).build());

    validateAsWritten(PRIVATE_METHOD, Map.of("accept", List.of("override")), forbidden);

    assertThat(rules(forbidden)).containsExactly(RuleId.GB0104, RuleId.GB0112);
  }

  @Test
  void thePolicyCanRequireAnExpiryAndListingValueIsRedundant() {
    Policy policy = Policy.builder().requiredAttributes(List.of("value", "until")).build();
    Diagnostics missing = new Diagnostics(policy);
    Diagnostics blank = new Diagnostics(policy);
    Diagnostics complete = new Diagnostics(policy);

    assertThat(validate(PRIVATE_METHOD, Map.of("value", "why"), missing)).isTrue();
    validateAsWritten(PRIVATE_METHOD, Map.of("value", " ", "until", ""), blank);
    validate(PRIVATE_METHOD, Map.of("value", "why", "until", "2.0.0"), complete);

    assertThat(missing.all())
        .extracting(Diagnostic::rule, Diagnostic::message)
        .containsExactly(
            tuple(RuleId.GB0113, "the project's GlassBox policy requires a version in until"));
    assertThat(rules(blank)).containsExactly(RuleId.GB0112, RuleId.GB0113);
    assertThat(complete.all()).isEmpty();
  }

  @Test
  void aMissingRequiredAttributeHasItsOwnSeverity() {
    Diagnostics diagnostics =
        new Diagnostics(
            Policy.builder()
                .requiredAttributes(List.of("until"))
                .severity(RuleId.GB0112, Severity.WARN)
                .build());

    validateAsWritten(PRIVATE_METHOD, Map.of(), diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .containsExactly(tuple(RuleId.GB0112, Severity.WARN), tuple(RuleId.GB0113, Severity.ERROR));
    assertThat(diagnostics.hasErrors()).isTrue();
  }

  @Test
  void aReasonIsAlwaysRequired() {
    Diagnostics missing = new Diagnostics(Policy.defaults());
    Diagnostics empty = new Diagnostics(Policy.defaults());
    Diagnostics blank = new Diagnostics(Policy.defaults());
    Diagnostics given = new Diagnostics(Policy.defaults());

    assertThat(validateAsWritten(PRIVATE_METHOD, Map.of(), missing)).isTrue();
    validateAsWritten(PRIVATE_METHOD, Map.of("value", ""), empty);
    validateAsWritten(PRIVATE_METHOD, Map.of("value", " \t"), blank);
    validateAsWritten(PRIVATE_METHOD, Map.of("value", "why"), given);

    assertThat(missing.all())
        .extracting(Diagnostic::rule, Diagnostic::severity, Diagnostic::message)
        .containsExactly(
            tuple(
                RuleId.GB0112,
                Severity.ERROR,
                "a reason is required: write @GlassBox(\"why the test needs this\")"));
    assertThat(rules(empty)).containsExactly(RuleId.GB0112);
    assertThat(rules(blank)).containsExactly(RuleId.GB0112);
    assertThat(given.all()).isEmpty();
  }

  @Test
  void theMissingReasonCanBeDowngradedToAWarning() {
    Diagnostics diagnostics =
        new Diagnostics(Policy.builder().severity(RuleId.GB0112, Severity.WARN).build());

    validateAsWritten(PRIVATE_METHOD, Map.of(), diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .containsExactly(tuple(RuleId.GB0112, Severity.WARN));
    assertThat(diagnostics.hasErrors()).isFalse();
  }

  @Test
  void aReasonMissingForAcceptAndThePolicyIsReportedOnce() {
    Diagnostics diagnostics =
        new Diagnostics(Policy.builder().requiredAttributes(List.of("value")).build());

    validateAsWritten(PRIVATE_METHOD, Map.of("accept", List.of("override")), diagnostics);

    assertThat(rules(diagnostics)).containsExactly(RuleId.GB0110);
  }

  @Test
  void auditDataIsOptionalUnlessThePolicyRequiresIt() {
    Diagnostics diagnostics = new Diagnostics(Policy.defaults());

    DeclarationValidator.checkAudit(PRIVATE_METHOD, null, diagnostics);
    DeclarationValidator.checkAudit(PRIVATE_METHOD, new GlassBoxAuditSpec(0, ""), diagnostics);

    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void aRequiredRiskNeedsAnAuditThatRatesTheElement() {
    Policy policy = Policy.builder().requiredAudit(List.of("risk")).build();
    Diagnostics diagnostics = new Diagnostics(policy);

    DeclarationValidator.checkAudit(PRIVATE_METHOD, null, diagnostics);
    DeclarationValidator.checkAudit(PRIVATE_METHOD, new GlassBoxAuditSpec(0, "PAY-1"), diagnostics);
    DeclarationValidator.checkAudit(PRIVATE_METHOD, new GlassBoxAuditSpec(2, ""), diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule, Diagnostic::severity, Diagnostic::message)
        .containsExactly(
            tuple(
                RuleId.GB0108,
                Severity.ERROR,
                "the project's GlassBox policy requires audit data: risk;"
                    + " add @GlassBoxAudit(risk = GlassBoxAudit.LOW)"),
            tuple(
                RuleId.GB0108,
                Severity.ERROR,
                "the project's GlassBox policy requires audit data: risk;"
                    + " add @GlassBoxAudit(risk = GlassBoxAudit.LOW)"));
  }

  @Test
  void aRequiredTicketNeedsANonBlankTicket() {
    Policy policy = Policy.builder().requiredAudit(List.of("ticket")).build();
    Diagnostics diagnostics = new Diagnostics(policy);

    DeclarationValidator.checkAudit(PRIVATE_METHOD, new GlassBoxAuditSpec(3, " "), diagnostics);
    DeclarationValidator.checkAudit(PRIVATE_METHOD, new GlassBoxAuditSpec(0, "PAY-1"), diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::message)
        .containsExactly(
            "the project's GlassBox policy requires audit data: ticket;"
                + " add @GlassBoxAudit(ticket = \"...\")");
  }

  @Test
  void bothRequiredItemsAreReportedInOneFinding() {
    Policy policy = Policy.builder().requiredAudit(List.of("ticket", "risk")).build();
    Diagnostics diagnostics = new Diagnostics(policy);

    DeclarationValidator.checkAudit(PRIVATE_METHOD, null, diagnostics);
    DeclarationValidator.checkAudit(PRIVATE_METHOD, new GlassBoxAuditSpec(1, "PAY-1"), diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::message)
        .containsExactly(
            "the project's GlassBox policy requires audit data: risk, ticket;"
                + " add @GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"...\")");
  }

  @Test
  void theMissingAuditCanBeLoweredToAWarning() {
    Policy policy =
        Policy.builder()
            .requiredAudit(List.of("risk"))
            .severity(RuleId.GB0108, Severity.WARN)
            .build();
    Diagnostics diagnostics = new Diagnostics(policy);

    DeclarationValidator.checkAudit(PRIVATE_METHOD, null, diagnostics);

    assertThat(diagnostics.all())
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .containsExactly(tuple(RuleId.GB0108, Severity.WARN));
    assertThat(diagnostics.hasErrors()).isFalse();
  }

  @Test
  void appliesDenyListsOfThePolicy() {
    Policy policy =
        Policy.builder()
            .denyTargets(PatternList.of(List.of(".*\\.api\\..*")))
            .denyMemberNames(PatternList.of(List.of("(?i).*(password|token).*")))
            .denyMemberTypes(PatternList.of(List.of("char\\[\\]")))
            .build();
    Diagnostics diagnostics = new Diagnostics(policy);

    assertThat(
            validate(
                method("com.acme.api.Client", "x", "()V", Visibility.PRIVATE),
                Map.of(),
                diagnostics))
        .isFalse();
    assertThat(
            validate(
                field("com.acme.Login", "apiToken", "Ljava/lang/String;", Visibility.PRIVATE),
                Map.of(),
                diagnostics))
        .isFalse();
    assertThat(
            validate(
                field("com.acme.Login", "secret", "[C", Visibility.PRIVATE), Map.of(), diagnostics))
        .isFalse();
    assertThat(rules(diagnostics)).containsExactly(RuleId.GB0106, RuleId.GB0107, RuleId.GB0107);
    assertThat(diagnostics.all().get(2).message()).contains("char[]");
  }

  @Test
  void reportsExpiryAndClosesWhenConfigured() {
    Map<String, Object> raw = Map.of("value", "legacy", "until", "2.0.0");
    Diagnostics snapshot =
        new Diagnostics(Policy.builder().projectVersion("2.0.0-SNAPSHOT").build());
    Diagnostics released = new Diagnostics(Policy.builder().projectVersion("2.0.0").build());
    Diagnostics closing =
        new Diagnostics(Policy.builder().projectVersion("2.1.0").closeExpired(true).build());

    assertThat(validate(PRIVATE_METHOD, raw, snapshot)).isTrue();
    assertThat(validate(PRIVATE_METHOD, raw, released)).isTrue();
    assertThat(validate(PRIVATE_METHOD, raw, closing)).isFalse();
    assertThat(snapshot.all()).isEmpty();
    assertThat(rules(released)).containsExactly(RuleId.GB0502);
    assertThat(rules(closing)).containsExactly(RuleId.GB0502);
  }

  @Test
  void aProjectVersionWithoutLeadingNumbersWarnsThatUntilCannotBeChecked() {
    Map<String, Object> raw = Map.of("value", "legacy", "until", "2.0.0");
    Diagnostics diagnostics =
        new Diagnostics(Policy.builder().projectVersion("unspecified").closeExpired(true).build());

    assertThat(validate(PRIVATE_METHOD, raw, diagnostics)).isTrue();

    assertThat(diagnostics.all())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0502);
          assertThat(d.severity()).isEqualTo(Severity.WARN);
          assertThat(d.message()).contains("unspecified").contains("until").contains("not checked");
        });
  }

  @Test
  void aProjectVersionWithAQualifierExpiresByItsNumbers() {
    Map<String, Object> raw = Map.of("value", "legacy", "until", "6.4.0");
    Diagnostics diagnostics =
        new Diagnostics(Policy.builder().projectVersion("6.4.0.Final").build());

    validate(PRIVATE_METHOD, raw, diagnostics);

    assertThat(rules(diagnostics)).containsExactly(RuleId.GB0502);
  }

  @ParameterizedTest
  @ValueSource(strings = {"2.0,1", "1..0", "2.0.0-rc_1", "6.4.0.Final"})
  void untilIsParsedStrictly(String until) {
    Diagnostics diagnostics = new Diagnostics(Policy.builder().projectVersion("1.0.0").build());

    validate(PRIVATE_METHOD, Map.of("value", "legacy", "until", until), diagnostics);

    assertThat(rules(diagnostics)).containsExactly(RuleId.GB0103);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "6.4.0.CR1",
        "6.4.0.M1",
        "6.4.0.Alpha1",
        "6.4.0.RC2",
        "6.4.0.BUILD-SNAPSHOT",
        "6.4.0-SNAPSHOT"
      })
  void aPreReleaseProjectIsNotExpiredAtItsOwnRelease(String projectVersion) {
    Diagnostics diagnostics =
        new Diagnostics(Policy.builder().projectVersion(projectVersion).build());

    validate(PRIVATE_METHOD, Map.of("value", "legacy", "until", "6.4.0"), diagnostics);

    assertThat(rules(diagnostics)).isEmpty();
  }

  @ParameterizedTest
  @ValueSource(strings = {"6.4.0.Final", "6.4.0.RELEASE", "6.4.0.GA"})
  void aReleaseQualifierIsExpiredAtItsRelease(String projectVersion) {
    Diagnostics diagnostics =
        new Diagnostics(Policy.builder().projectVersion(projectVersion).build());

    validate(PRIVATE_METHOD, Map.of("value", "legacy", "until", "6.4.0"), diagnostics);

    assertThat(rules(diagnostics)).containsExactly(RuleId.GB0502);
  }

  @ParameterizedTest
  @CsvSource({
    "2.0.0-SNAPSHOT, 2.0.0-rc.1, false",
    "2.0.0-SNAPSHOT, 2.0.0-beta, false",
    "2.0.0-SNAPSHOT, 2.0.0-alpha, false",
    "6.4.0.RC2, 6.4.0-RC3, false",
    "6.4.0.RC9, 6.4.0-RC10, false",
    "6.4.0.RC3, 6.4.0-RC3, true",
    "6.4.0.RC10, 6.4.0-RC9, true",
    "6.4.0.Final, 6.4.0-RC3, true"
  })
  void aPreReleaseUntilIsReachedByTheStageAndNumberOfAMarkerProject(
      String projectVersion, String until, boolean expired) {
    Diagnostics diagnostics =
        new Diagnostics(Policy.builder().projectVersion(projectVersion).build());

    validate(PRIVATE_METHOD, Map.of("value", "legacy", "until", until), diagnostics);

    assertThat(rules(diagnostics)).isEqualTo(expired ? List.of(RuleId.GB0502) : List.of());
  }

  @Test
  void policyCanChangeSeverities() {
    Policy policy = Policy.builder().severity(RuleId.GB0102, Severity.NONE).build();
    Diagnostics diagnostics = new Diagnostics(policy);

    validate(method("com.acme.Calc", "apply", "()V", Visibility.PUBLIC), Map.of(), diagnostics);

    assertThat(diagnostics.all()).isEmpty();
  }

  @Test
  void selectableExcludesSyntheticAndStaticInitializers() {
    ElementInfo clinit = method("com.acme.Calc", "<clinit>", "()V", Visibility.PACKAGE);
    ElementInfo lambda =
        member(
            ElementKind.METHOD,
            "com.acme.Calc",
            "lambda$apply$0",
            "()V",
            Visibility.PRIVATE,
            ElementKind.CLASS,
            ElementInfo.Flag.SYNTHETIC);

    assertThat(DeclarationValidator.isSelectable(clinit)).isFalse();
    assertThat(DeclarationValidator.isSelectable(lambda)).isFalse();
    assertThat(DeclarationValidator.isSelectable(PRIVATE_METHOD)).isTrue();
  }

  /** Validates with a reason added unless the declaration names one, to test everything else. */
  private static boolean validate(
      ElementInfo element, Map<String, ?> raw, Diagnostics diagnostics) {
    Map<String, Object> withReason = new HashMap<>(raw);
    withReason.putIfAbsent("value", "why");
    return validateAsWritten(element, withReason, diagnostics);
  }

  private static boolean validateAsWritten(
      ElementInfo element, Map<String, ?> raw, Diagnostics diagnostics) {
    GlassBoxSpec spec = GlassBoxSpec.parse(raw, element, diagnostics);
    return DeclarationValidator.validate(element, spec, diagnostics);
  }

  private static List<RuleId> rules(Diagnostics diagnostics) {
    return diagnostics.all().stream().map(Diagnostic::rule).toList();
  }
}
