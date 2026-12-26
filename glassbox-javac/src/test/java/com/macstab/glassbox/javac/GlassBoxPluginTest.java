/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import javax.tools.Diagnostic.Kind;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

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

          @GlassBox(value = "exercised by the test", constructors = true)
          class Calc {
            @GlassBox("reason") private int counter;
            @GlassBox(value = "exercised by the test", visibility = GlassBox.PACKAGE) private void step() {}
            @GlassBox(value = "exercised by the test", testClasses = "{class}Test", allow = GlassBox.READ) private int state;
            @GlassBox(value = "exercised by the test", all = true) private static class Nested { private int x; }
          }
          """,
          "com/acme/Rate.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox(value = "exercised by the test", constructors = true)
          record Rate(@GlassBox("exercised by the test") String code, int value) {}
          """,
          "com/acme/Color.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox(value = "exercised by the test", all = true)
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
                @GlassBox("exercised by the test")
                interface Port {
                  @GlassBox("exercised by the test") private int id() { return 1; }
                }
                """,
                "com/acme/Color.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                enum Color {
                  RED;
                  @GlassBox("exercised by the test") Color() {}
                }
                """,
                "com/acme/Local.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Local {
                  Object make() {
                    @GlassBox("exercised by the test") class Inside {}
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
                  @GlassBox(value = "exercised by the test", visibility = "private") private int a;
                  @GlassBox(value = "exercised by the test", testClasses = "(broken") private int b;
                  @GlassBox(value = "exercised by the test", all = true) private int c;
                  @GlassBox(accept = GlassBox.OVERRIDE) private void d() {}
                  @GlassBox(value = "exercised by the test", until = "soon") private int e;
                  @GlassBox("exercised by the test") public int f;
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
                @GlassBox("exercised by the test")
                record Rate(String code) {}
                """,
                "com/acme/Plain.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox("exercised by the test")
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
  void anEnumGetsNoHintToOpenAConstructorThatCannotBeOpened(@TempDir Path dir) {
    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir,
            17,
            Map.of(
                "com/acme/Color.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox("exercised by the test")
                enum Color { RED }
                """,
                "com/acme/Shade.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox(value = "exercised by the test", constructors = true)
                enum Shade { DARK }
                """),
            true);

    // Enum constructors are never opened (GB0101), so constructors = true changes nothing.
    assertThat(result.glassBox()).isEmpty();
  }

  @Test
  void hintsAtImplicitConstructorWhenTheSelectionLeavesConstructorsOut(@TempDir Path dir) {
    // fields = true opens the type and its fields; only all or constructors open the constructor.
    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir,
            17,
            Map.of(
                "com/acme/Plain.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox(value = "exercised by the test", fields = true)
                class Plain { private int x; }
                """),
            true);

    assertThat(result.success()).isTrue();
    assertThat(result.glassBox())
        .singleElement()
        .satisfies(f -> {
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
                class Client { @GlassBox("exercised by the test") private void call() {} }
                """,
                "com/acme/Login.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Login {
                  @GlassBox("exercised by the test") private String apiToken;
                  @GlassBox("exercised by the test") public int open;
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
  void reportsTheExpiryThePolicyFileRequires(@TempDir Path dir) throws Exception {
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
                  @GlassBox("pricing rules") private int a;
                  @GlassBox(value = "pricing rules", until = "2.0.0") private int b;
                }
                """),
            true,
            "policy=" + policyFile.toUri());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::message, PluginCompiler.Finding::line)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                "[GB0113] com.acme.Calc.a: the project's GlassBox policy requires a version in until",
                4L));
  }

  @Test
  void theVersionArgumentDecidesWhetherAnUntilHasExpired(@TempDir Path dir) throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(
        policyFile,
        PolicyJson.write(Policy.builder().requiredAttributes(List.of("value", "until")).build()));
    Map<String, String> sources =
        Map.of(
            "com/acme/Calc.java",
            """
            package com.acme;
            import com.macstab.glassbox.GlassBox;
            class Calc {
              @GlassBox(value = "pricing rules", until = "2.0.0") private int b;
            }
            """);

    PluginCompiler.Result before =
        PluginCompiler.compile(
            dir.resolve("before"),
            17,
            sources,
            true,
            "policy=" + policyFile.toUri(),
            "version=1.9.0");
    PluginCompiler.Result after =
        PluginCompiler.compile(
            dir.resolve("after"),
            17,
            sources,
            true,
            "version=2.0.0%2Bbuild5",
            "policy=" + policyFile.toUri());

    assertThat(before.glassBox()).isEmpty();
    assertThat(after.glassBox())
        .extracting(PluginCompiler.Finding::message)
        .singleElement()
        .asString()
        .startsWith(
            "[GB0502] com.acme.Calc.b: expired: until = 2.0.0, project version is 2.0.0+build5");
  }

  @Test
  void aPolicyFileOfAnotherVersionIsAWarningOfTheCompilationNotAJulLine(@TempDir Path dir)
      throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(policyFile, "{\"severities\": {\"GB9999\": \"ERROR\"}}");

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("build"),
            17,
            Map.of("com/acme/Calc.java", "package com.acme; class Calc {}"),
            true,
            "policy=" + policyFile.toUri());

    assertThat(result.success()).isTrue();
    assertThat(result.findings())
        .filteredOn(f -> f.kind() == Kind.WARNING)
        .singleElement()
        .extracting(PluginCompiler.Finding::message)
        .asString()
        .contains("GB9999", "ignores");
  }

  @Test
  void aPendingWarningDoesNotHideTheCompilersOwnErrorWhenNoFileIsCompiled(@TempDir Path dir)
      throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(policyFile, "{\"severities\": {\"GB9999\": \"ERROR\"}}");
    String processorPath = System.getProperty("java.class.path");
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();

    // Only class names: javac rejects them and ends the compilation without any compilation unit.
    boolean success =
        compiler
            .getTask(
                null,
                null,
                diagnostics,
                List.of(
                    "-processorpath",
                    processorPath,
                    "-Xplugin:GlassBox policy=" + policyFile.toUri(),
                    "-d",
                    dir.resolve("classes").toString()),
                List.of("java.lang.Object"),
                null)
            .call();

    assertThat(success).isFalse();
    assertThat(diagnostics.getDiagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.getKind()).isEqualTo(Kind.ERROR);
          assertThat(d.getMessage(null)).contains("Class names");
        });
  }

  private static final Map<String, String> UNEXPLAINED =
      Map.of(
          "com/acme/Calc.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          class Calc {
            @GlassBox private int missing;
            @GlassBox("") private int empty;
            @GlassBox("  ") private int blank;
            @GlassBox(visibility = GlassBox.PACKAGE) private int onlyOtherAttributes;
            @GlassBox("counter is internal") private int explained;
          }
          """);

  @Test
  void everyGlassBoxNeedsANonBlankReason(@TempDir Path dir) {
    PluginCompiler.Result result = PluginCompiler.compile(dir, 17, UNEXPLAINED, true);

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .extracting(
            PluginCompiler.Finding::line,
            f -> f.message().substring(1, 7),
            PluginCompiler.Finding::kind)
        .doesNotContain(org.assertj.core.groups.Tuple.tuple(8L, "GB0112", Kind.ERROR))
        .contains(
            org.assertj.core.groups.Tuple.tuple(4L, "GB0112", Kind.ERROR),
            org.assertj.core.groups.Tuple.tuple(5L, "GB0112", Kind.ERROR),
            org.assertj.core.groups.Tuple.tuple(6L, "GB0112", Kind.ERROR),
            org.assertj.core.groups.Tuple.tuple(7L, "GB0112", Kind.ERROR));
    assertThat(result.glassBox().get(0).message())
        .contains("a reason is required: write @GlassBox(\"why the test needs this\")");
  }

  @Test
  void theMissingReasonCanBeLoweredToAWarning(@TempDir Path dir) throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(
        policyFile,
        PolicyJson.write(Policy.builder().severity(RuleId.GB0112, Severity.WARN).build()));

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("build"), 17, UNEXPLAINED, true, "policy=" + policyFile.toUri());

    assertThat(result.success()).isTrue();
    assertThat(result.glassBox())
        .extracting(f -> f.message().substring(1, 7), PluginCompiler.Finding::kind)
        .contains(org.assertj.core.groups.Tuple.tuple("GB0112", Kind.WARNING))
        .doesNotContain(org.assertj.core.groups.Tuple.tuple("GB0112", Kind.ERROR));
  }

  private static final Map<String, String> AUDITED =
      Map.of(
          "com/acme/Calc.java",
          """
          package com.acme;
          import com.macstab.glassbox.GlassBox;
          import com.macstab.glassbox.GlassBoxAudit;
          class Calc {
            @GlassBox("bare") private int bare;
            @GlassBox("rated") @GlassBoxAudit(risk = GlassBoxAudit.HIGH) private int rated;
            @GlassBox("ticketed") @GlassBoxAudit(ticket = "PAY-1") private int ticketed;
            @GlassBox("blank ticket") @GlassBoxAudit(risk = 1, ticket = " ") private int blankTicket;
            @GlassBox("complete") @GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "PAY-2") private int complete;
            @GlassBoxAudit(ticket = "PAY-3") private int notOpened;
            @GlassBox(value = "type", all = true) @GlassBoxAudit(risk = 2, ticket = "PAY-4")
            private static class Nested { private int covered; }
          }
          """);

  @Test
  void auditDataIsOptionalByDefault(@TempDir Path dir) {
    PluginCompiler.Result result = PluginCompiler.compile(dir, 17, AUDITED, true);

    assertThat(result.success()).isTrue();
    assertThat(result.glassBox())
        .extracting(f -> f.message().substring(1, 7))
        .doesNotContain("GB0108");
  }

  @Test
  void theAuditDataThePolicyFileRequiresIsReportedAtTheAnnotation(@TempDir Path dir)
      throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(
        policyFile,
        PolicyJson.write(Policy.builder().requiredAudit(List.of("risk", "ticket")).build()));

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("build"), 17, AUDITED, true, "policy=" + policyFile.toUri());

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .extracting(
            PluginCompiler.Finding::line,
            f -> f.message().substring(1, 7),
            PluginCompiler.Finding::kind)
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple(5L, "GB0108", Kind.ERROR),
            org.assertj.core.groups.Tuple.tuple(6L, "GB0108", Kind.ERROR),
            org.assertj.core.groups.Tuple.tuple(7L, "GB0108", Kind.ERROR),
            org.assertj.core.groups.Tuple.tuple(8L, "GB0108", Kind.ERROR));
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .contains(
            org.assertj.core.groups.Tuple.tuple(
                5L,
                "[GB0108] com.acme.Calc.bare: the project's GlassBox policy requires audit data: risk, ticket;"
                    + " add @GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"...\")"),
            org.assertj.core.groups.Tuple.tuple(
                6L,
                "[GB0108] com.acme.Calc.rated: the project's GlassBox policy requires audit data: ticket;"
                    + " add @GlassBoxAudit(ticket = \"...\")"),
            org.assertj.core.groups.Tuple.tuple(
                7L,
                "[GB0108] com.acme.Calc.ticketed: the project's GlassBox policy requires audit data: risk;"
                    + " add @GlassBoxAudit(risk = GlassBoxAudit.LOW)"));
  }

  @Test
  void aRequiredRiskAloneIgnoresTheTicket(@TempDir Path dir) throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(
        policyFile, PolicyJson.write(Policy.builder().requiredAudit(List.of("risk")).build()));

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("build"), 17, AUDITED, true, "policy=" + policyFile.toUri());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(1, 7))
        .containsExactlyInAnyOrder(
            org.assertj.core.groups.Tuple.tuple(5L, "GB0108"),
            org.assertj.core.groups.Tuple.tuple(7L, "GB0108"));
  }

  @Test
  void theMissingAuditCanBeLoweredToAWarning(@TempDir Path dir) throws Exception {
    Path policyFile = dir.resolve("policy.json");
    Files.writeString(
        policyFile,
        PolicyJson.write(
            Policy.builder()
                .requiredAudit(List.of("risk", "ticket"))
                .severity(RuleId.GB0108, Severity.WARN)
                .build()));

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("build"), 17, AUDITED, true, "policy=" + policyFile.toUri());

    assertThat(result.success()).isTrue();
    assertThat(result.glassBox())
        .extracting(f -> f.message().substring(1, 7), PluginCompiler.Finding::kind)
        .contains(org.assertj.core.groups.Tuple.tuple("GB0108", Kind.WARNING))
        .doesNotContain(org.assertj.core.groups.Tuple.tuple("GB0108", Kind.ERROR));
  }

  @Test
  void rejectsUnknownPluginArguments() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> GlassBoxPlugin.readPolicy("verbose"))
        .hasMessageContaining("unknown plugin argument \"verbose\"");
    assertThat(GlassBoxPlugin.readPolicy()).isEqualTo(Policy.defaults());
    assertThat(GlassBoxPlugin.readPolicy("version=1.2.0").projectVersion()).isEqualTo("1.2.0");
  }

  @Test
  void theVersionIsPercentDecodedAndAPlusStaysAPlus() {
    assertThat(GlassBoxPlugin.readPolicy("version=1.0.0+build.1").projectVersion())
        .isEqualTo("1.0.0+build.1");
    assertThat(GlassBoxPlugin.readPolicy("version=1.0.0%2Bbuild.1").projectVersion())
        .isEqualTo("1.0.0+build.1");
    assertThat(GlassBoxPlugin.readPolicy("version=1.0%20rc").projectVersion()).isEqualTo("1.0 rc");
    assertThat(GlassBoxPlugin.readPolicy("version=1.0-%C3%A4").projectVersion())
        .isEqualTo("1.0-\u00e4");
    assertThat(GlassBoxPlugin.readPolicy("version=100%").projectVersion()).isEqualTo("100%");
    assertThat(GlassBoxPlugin.readPolicy("version=1%zz").projectVersion()).isEqualTo("1%zz");
  }
}
