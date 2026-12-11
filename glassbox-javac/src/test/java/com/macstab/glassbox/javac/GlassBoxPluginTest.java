/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import javax.tools.Diagnostic.Kind;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.macstab.glassbox.rules.PatternList;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

class GlassBoxPluginTest {

  private static final Map<String, String> VALID =
      Map.of(
          "com/acme/Calc.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox(constructors = true)
          class Calc {
            @GlassBox("reason") private int counter;
            @GlassBox(visibility = GlassBox.PACKAGE) private void step() {}
            @GlassBox(testClasses = "{class}Test", allow = GlassBox.READ) private int state;
            @GlassBox(all = true) private static class Nested { private int x; }
          }
          """,
          "com/acme/Rate.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox(constructors = true)
          record Rate(@GlassBox String code, int value) {}
          """,
          "com/acme/Color.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox(all = true)
          enum Color { RED; private int weight() { return 1; } }
          """);

  static IntStream releases() {
    return PluginCompiler.releases();
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void validDeclarationsCompileWithoutFindingsAndIdenticalOutput(int release, @TempDir Path dir) {
    PluginCompiler.Result with = PluginCompiler.compile(dir.resolve("with"), release, VALID, true);
    PluginCompiler.Result without =
        PluginCompiler.compile(dir.resolve("without"), release, VALID, false);

    assertThat(with.success()).as(with.findings().toString()).isTrue();
    assertThat(with.glassBox()).isEmpty();
    Map<String, byte[]> a = PluginCompiler.files(with.classes());
    Map<String, byte[]> b = PluginCompiler.files(without.classes());
    assertThat(a.keySet()).isEqualTo(b.keySet()).isNotEmpty();
    a.forEach((name, bytes) -> assertThat(b.get(name)).as(name).isEqualTo(bytes));
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void reportsUnsupportedTargetsAsErrorsAtTheAnnotation(int release, @TempDir Path dir) {
    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir,
            release,
            Map.of(
                "com/acme/Port.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox
                interface Port {
                  @GlassBox private int id() { return 1; }
                }
                """,
                "com/acme/Color.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                enum Color {
                  RED;
                  @GlassBox Color() {}
                }
                """,
                "com/acme/Local.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Local {
                  Object make() {
                    @GlassBox class Inside {}
                    return new Inside();
                  }
                }
                """),
            true);

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::kind, PluginCompiler.Finding::line)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple(Kind.ERROR, 5L),
            org.assertj.core.groups.Tuple.tuple(Kind.ERROR, 5L));
    assertThat(result.glassBox())
        .allSatisfy(f -> assertThat(f.message()).startsWith("[" + RuleId.GB0101 + "]"));
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void reportsInvalidAttributes(int release, @TempDir Path dir) {
    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir,
            release,
            Map.of(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Calc {
                  @GlassBox(visibility = "private") private int a;
                  @GlassBox(testClasses = "(broken") private int b;
                  @GlassBox(all = true) private int c;
                  @GlassBox(accept = GlassBox.OVERRIDE) private void d() {}
                  @GlassBox(until = "soon") private int e;
                  @GlassBox public int f;
                }
                """),
            true);

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .extracting(f -> f.message().substring(1, 7), PluginCompiler.Finding::line)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple("GB0103", 4L),
            org.assertj.core.groups.Tuple.tuple("GB0105", 5L),
            org.assertj.core.groups.Tuple.tuple("GB0104", 6L),
            org.assertj.core.groups.Tuple.tuple("GB0110", 7L),
            org.assertj.core.groups.Tuple.tuple("GB0103", 8L),
            org.assertj.core.groups.Tuple.tuple("GB0102", 9L));
    assertThat(result.glassBox())
        .filteredOn(f -> f.line() == 9L)
        .singleElement()
        .extracting(PluginCompiler.Finding::kind)
        .isEqualTo(Kind.WARNING);
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void hintsAtImplicitConstructorsThatStayClosed(int release, @TempDir Path dir) {
    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir,
            release,
            Map.of(
                "com/acme/Rate.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox
                record Rate(String code) {}
                """,
                "com/acme/Plain.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox
                class Plain {}
                """),
            true);

    assertThat(result.success()).isTrue();
    assertThat(result.glassBox())
        .hasSize(2)
        .allSatisfy(f -> {
          assertThat(f.kind()).isEqualTo(Kind.NOTE);
          assertThat(f.message())
              .startsWith("[GB0111]")
              .contains("implicit constructor stays package-private");
        });
  }

  @Test
  void appliesThePolicyFile(@TempDir Path dir) throws Exception {
    Policy policy =
        Policy.builder()
            .denyTargets(PatternList.of(List.of(".*\\.api\\..*")))
            .denyMemberNames(PatternList.of(List.of("(?i).*token.*")))
            .severity(RuleId.GB0102, Severity.ERROR)
            .build();
    Path policyFile = Files.createDirectories(dir.resolve("with space")).resolve("policy.json");
    Files.writeString(policyFile, PolicyJson.write(policy));

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("build"),
            17,
            Map.of(
                "com/acme/api/Client.java",
                """
                package com.acme.api;
                import com.macstab.glassbox.GlassBox;
                class Client { @GlassBox private void call() {} }
                """,
                "com/acme/Login.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Login {
                  @GlassBox private String apiToken;
                  @GlassBox public int open;
                }
                """),
            true,
            "policy=" + policyFile.toUri());

    assertThat(result.glassBox())
        .extracting(f -> f.message().substring(1, 7), PluginCompiler.Finding::kind)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple("GB0106", Kind.ERROR),
            org.assertj.core.groups.Tuple.tuple("GB0107", Kind.ERROR),
            org.assertj.core.groups.Tuple.tuple("GB0102", Kind.ERROR));
  }

  @Test
  void reportsTheAttributesThePolicyFileRequires(@TempDir Path dir) throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(
        policyFile,
        PolicyJson.write(Policy.builder().requiredAttributes(List.of("value", "until")).build()));

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("build"),
            17,
            Map.of(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Calc {
                  @GlassBox private int a;
                  @GlassBox(value = "pricing rules", until = "2.0.0") private int b;
                }
                """),
            true,
            "policy=" + policyFile.toUri());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::message, PluginCompiler.Finding::line)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                "[GB0112] the project's GlassBox policy requires a reason in value", 4L),
            org.assertj.core.groups.Tuple.tuple(
                "[GB0112] the project's GlassBox policy requires a version in until", 4L));
  }

  @Test
  void rejectsUnknownPluginArguments() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> GlassBoxPlugin.readPolicy("verbose"))
        .hasMessageContaining("unknown plugin argument \"verbose\"");
    assertThat(GlassBoxPlugin.readPolicy()).isEqualTo(Policy.defaults());
  }
}
