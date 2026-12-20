/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PolicyJsonTest {

  @Test
  void roundTripsEveryField() {
    Policy policy =
        Policy.builder()
            .denyTargets(PatternList.of(List.of(".*\\.api\\..*")))
            .denyMemberNames(PatternList.of(List.of(".*secret.*")))
            .denyMemberTypes(PatternList.of(List.of("char\\[\\]")))
            .access(
                new AccessRules(
                    PatternList.of(List.of("com\\.acme\\..*")),
                    PatternList.of(List.of("{class}Test")),
                    PatternList.of(List.of(".*\\.it")),
                    PatternList.of(List.of(".*Benchmark"))))
            .severity(RuleId.GB0301, Severity.WARN)
            .severity(RuleId.GB0102, Severity.NONE)
            .frameworkPackages(List.of("com.example.framework."))
            .allowAccept(false)
            .closeExpired(true)
            .requiredAttributes(List.of("value", "until"))
            .requiredAudit(List.of("risk", "ticket"))
            .moduleName("pricing \"core\"")
            .build();

    String json = PolicyJson.write(policy);
    Policy read = PolicyJson.read(json);

    assertThat(read).isEqualTo(policy);
    assertThat(PolicyJson.write(read)).isEqualTo(json);
  }

  @Test
  void theProjectVersionIsNotPartOfTheDocumentButAnOldOneIsStillRead() {
    Policy versioned = Policy.builder().projectVersion("1.2.3-SNAPSHOT").build();

    assertThat(PolicyJson.write(versioned))
        .doesNotContain("projectVersion")
        .isEqualTo(PolicyJson.write(Policy.defaults()));
    assertThat(PolicyJson.read("{\"format\": 1, \"projectVersion\": \"1.2.3-SNAPSHOT\"}"))
        .isEqualTo(versioned);
  }

  @Test
  void writesDeterministically() {
    Policy a =
        Policy.builder()
            .severity(RuleId.GB0502, Severity.WARN)
            .severity(RuleId.GB0102, Severity.INFO)
            .build();
    Policy b =
        Policy.builder()
            .severity(RuleId.GB0102, Severity.INFO)
            .severity(RuleId.GB0502, Severity.WARN)
            .build();

    assertThat(PolicyJson.write(a)).isEqualTo(PolicyJson.write(b));
  }

  @Test
  void readsAnEmptyDocumentAsDefaults() {
    assertThat(PolicyJson.read("{}")).isEqualTo(Policy.defaults());
  }

  @Test
  void rejectsInvalidContent() {
    assertThatThrownBy(() -> PolicyJson.read("{\"format\": 2}"))
        .hasMessageContaining("Unsupported GlassBox policy format 2");
    assertThatThrownBy(() -> PolicyJson.read("{\"severities\": {\"GB0301\": \"loud\"}}"))
        .hasMessageContaining("Unknown severity \"loud\"");
    assertThatThrownBy(() -> PolicyJson.read("{\"denyTargets\": [\"(x\"]}"))
        .hasMessageContaining("Invalid pattern \"(x\" in denyTargets");
    assertThatThrownBy(() -> PolicyJson.read("{\"denyTargets\": \"x\"}"))
        .hasMessageContaining("denyTargets must be an array of strings");
  }

  @Test
  void unknownRulesAndRequiredItemsAreIgnoredWithOneWarningAndTheRestApplies() {
    List<String> warnings = new ArrayList<>();

    Policy policy =
        PolicyJson.read(
            """
            {"severities": {"GB9999": "ERROR", "GB0301": "WARN", "GB8888": "NONE"},
             "requiredAttributes": ["until", "owner"],
             "requiredAudit": ["ticket", "team"],
             "allowAccept": false}
            """,
            warnings::add);

    assertThat(policy.severities()).containsOnly(Map.entry(RuleId.GB0301, Severity.WARN));
    assertThat(policy.requiredAttributes()).containsExactly("until");
    assertThat(policy.requiredAudit()).containsExactly("ticket");
    assertThat(policy.allowAccept()).isFalse();
    assertThat(warnings)
        .singleElement()
        .asString()
        .contains("GB9999", "GB8888", "owner", "team", "ignores");
  }

  @Test
  void anUnknownRuleIsIgnoredWhateverItsValueIs() {
    List<String> warnings = new ArrayList<>();

    Policy policy =
        PolicyJson.read(
            "{\"severities\": {\"GB0999\": \"fatal\", \"GB0301\": \"WARN\"}}", warnings::add);

    assertThat(policy.severities()).containsOnly(Map.entry(RuleId.GB0301, Severity.WARN));
    assertThat(warnings).singleElement().asString().contains("GB0999");
  }

  @Test
  void theFormatMayBeWrittenAsADecimalOne() {
    assertThat(PolicyJson.read("{\"format\": 1.0}")).isEqualTo(PolicyJson.read("{\"format\": 1}"));
    assertThatThrownBy(() -> PolicyJson.read("{\"format\": 1.5}"))
        .hasMessageContaining("Unsupported GlassBox policy format 1.5");
  }

  @Test
  void aFormatWrittenAsTextIsUnsupported() {
    assertThatThrownBy(() -> PolicyJson.read("{\"format\": \"1\"}"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Unsupported GlassBox policy format 1;");
  }

  @Test
  void aPolicyWithOnlyKnownEntriesWarnsAboutNothing() {
    List<String> warnings = new ArrayList<>();

    PolicyJson.read(PolicyJson.write(Policy.defaults()), warnings::add);

    assertThat(warnings).isEmpty();
  }

  @Test
  void jsonParsesAndWritesAllValueTypes() {
    Object parsed =
        Json.parse(
            "{\"s\": \"a\\\"b\\u00e4\\n\", \"n\": -12, \"d\": 1.5e2, \"t\": true, \"z\": null,"
                + " \"l\": [1, [], {}]}");

    assertThat(parsed)
        .isEqualTo(
            new LinkedHashMap<>(
                Map.of(
                    "s",
                    "a\"bä\n",
                    "n",
                    -12L,
                    "d",
                    150.0,
                    "t",
                    true,
                    "l",
                    List.of(1L, List.of(), Map.of()))) {
              {
                put("z", null);
              }
            });
    assertThat(Json.write(Map.of("k", List.of("v"))))
        .isEqualTo("{\n  \"k\": [\n    \"v\"\n  ]\n}\n");
    assertThatThrownBy(() -> Json.parse("{\"a\": 1,}"))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> Json.parse("[1] x")).hasMessageContaining("trailing content");
  }
}
