/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.PatternList;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;

/** The policy's deny lists bind a {@code @GlassBox.For} declaration like a {@code @GlassBox}. */
class ForDeclarationPolicyTest {

  private static final Map<String, String> LIBRARY =
      Map.of(
          "com/acme/sdk/Client.java",
          """
          package com.acme.sdk;

          public class Client {
            private int retries;

            private void reset() { retries = 0; }

            private void connect() {}
          }
          """);

  @TempDir Path dir;

  @Test
  void aDeniedTargetTypeOpensNothing() {
    LibraryReport report =
        transform(
            Map.of("fields", List.of("retries")),
            Policy.builder().denyTargets(PatternList.of(List.of("com\\.acme\\.sdk\\.Client"))));

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0106);
          assertThat(d.message()).contains("type com.acme.sdk.Client is denied");
        });
    assertThat(report.replacements()).isEmpty();
    assertThat(report.widenings()).isEmpty();
  }

  @Test
  void aSelectedMemberWithADeniedNameIsLeftOutOfTheSelection() {
    LibraryReport report =
        transform(
            Map.of("all", true),
            Policy.builder().denyMemberNames(PatternList.of(List.of("reset"))));

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule, d -> d.message().contains("member name \"reset\" is denied"))
        .containsExactly(Tuple.tuple(RuleId.GB0107, true));
  }

  private LibraryReport transform(Map<String, Object> attributes, Policy.Builder policy) {
    Path library = Fixtures.compile(dir.resolve("lib"), 17, LIBRARY);
    Map<String, Object> withReason = new HashMap<>(attributes);
    withReason.put("reason", "exercised by the test");
    return LibraryTransformer.transform(
        List.of(
            new Declaration(
                "com.acme.ClientTest",
                "com.acme.sdk.Client",
                withReason,
                "com/acme/ClientTest.java",
                7)),
        List.of(library),
        List.of(),
        dir.resolve("out"),
        Options.defaults().withPolicy(policy.build()));
  }
}
