/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import javax.tools.Diagnostic;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

class TestApiCheckerTest {

  private static final Map<String, String> SOURCES =
      Map.of(
          "com/acme/Shop.java",
          """
          package com.acme;

          import com.macstab.glassbox.api.GlassBoxFor;
          import com.macstab.glassbox.api.Visibility;

          class Shop {
            @GlassBoxFor(reason = "exercised by the test") Object misplaced;
            Visibility level = Visibility.PUBLIC;
          }
          """);

  @TempDir Path dir;

  @Test
  void mainCodeMustNotUseTheTestApi() {
    PluginCompiler.Result result =
        PluginCompiler.compile(dir.resolve("main"), 17, SOURCES, true, "scope=main");

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .filteredOn(f -> f.message().startsWith("[GB0212]"))
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 50))
        .containsExactly(
            tuple(7L, "[GB0212] com.macstab.glassbox.api.GlassBoxFor: is "),
            tuple(8L, "[GB0212] com.macstab.glassbox.api.Visibility: is G"),
            tuple(8L, "[GB0212] com.macstab.glassbox.api.Visibility: is G"));
  }

  private static final Map<String, String> VALID_SOURCES =
      Map.of(
          "com/acme/Shop.java",
          """
          package com.acme;

          import com.macstab.glassbox.api.Visibility;

          class Shop {
            Visibility level = Visibility.PUBLIC;
          }
          """);

  @Test
  void allowMainDowngradesTheFindingsToWarnings() {
    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("allowed"), 17, VALID_SOURCES, true, "scope=main", "allowMain=true");

    assertThat(result.success()).isTrue();
    assertThat(result.glassBox())
        .filteredOn(f -> f.message().startsWith("[GB0212]"))
        .isNotEmpty()
        .allMatch(f -> f.kind() == Diagnostic.Kind.WARNING);
  }

  @Test
  void aRuleLoweredToInfoIsPrintedAsANote() throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(
        policyFile,
        PolicyJson.write(Policy.builder().severity(RuleId.GB0212, Severity.INFO).build()));

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("info"),
            17,
            VALID_SOURCES,
            true,
            "scope=main",
            "policy=" + policyFile.toUri());

    assertThat(result.success()).isTrue();
    assertThat(result.glassBox())
        .filteredOn(f -> f.message().startsWith("[GB0212]"))
        .isNotEmpty()
        .allMatch(f -> f.kind() == Diagnostic.Kind.NOTE);
  }

  @Test
  void aStaticallyImportedConstantOfTheTestApiIsAUseToo() {
    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("static"),
            17,
            Map.of(
                "com/acme/Shop.java",
                """
                package com.acme;

                import static com.macstab.glassbox.api.Visibility.PUBLIC;

                class Shop {
                  Object level = PUBLIC;
                }
                """),
            true,
            "scope=main");

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 50))
        .containsExactly(tuple(6L, "[GB0212] com.macstab.glassbox.api.Visibility: is G"));
  }

  @Test
  void testCodeAndUnknownScopesMayUseIt() {
    assertThat(
            PluginCompiler.compile(dir.resolve("test"), 17, SOURCES, true, "scope=test").glassBox())
        .extracting(PluginCompiler.Finding::message)
        .noneMatch(message -> message.startsWith("[GB0212]"));
    assertThat(PluginCompiler.compile(dir.resolve("none"), 17, SOURCES, true).glassBox())
        .extracting(PluginCompiler.Finding::message)
        .noneMatch(message -> message.startsWith("[GB0212]"));
  }
}
