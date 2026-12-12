/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Runs every case of {@code ide/golden/declarations} through the javac plugin and compares its
 * findings to the {@code javac:} line of the case's {@code expected.txt}. One data format, shared
 * with the jdt-fixes and the IntelliJ golden tests; see {@link GoldenCases}.
 */
class GoldenDeclarationsTest {

  private static final Pattern RULE_ID = Pattern.compile("\\[(GB\\d{4})]");

  static Stream<Path> cases() throws IOException {
    Path root = Path.of(System.getProperty("glassbox.goldenDeclarations"));
    try (Stream<Path> stream = Files.list(root)) {
      return stream.filter(Files::isDirectory).sorted().toList().stream();
    }
  }

  @ParameterizedTest
  @MethodSource("cases")
  void matchesTheGoldenCase(Path dir, @TempDir Path work) throws IOException {
    String id = dir.getFileName().toString();
    List<String> expected = GoldenCases.expected(dir.resolve("expected.txt"), "javac");
    List<String> actual = run(id, dir, work);
    assertThat(actual).as(id).containsExactlyInAnyOrderElementsOf(expected);
  }

  /**
   * Compiles the case's sources with the plugin enabled and collects its findings. A main-code only
   * case (no {@code Test.java}) is compiled directly; a case with a {@code Test.java} compiles
   * {@code Main.java} as a library first, as the real build separates main and test compilation, so
   * the target class is never "compiled together with the tests".
   */
  private static List<String> run(String id, Path dir, Path work) throws IOException {
    String main = Files.readString(dir.resolve("Main.java"));
    Path testFile = dir.resolve("Test.java");
    List<String> pluginArgs = new ArrayList<>();
    if (id.startsWith("gb0212")) {
      pluginArgs.add("scope=main");
    }
    if (Files.exists(dir.resolve("policy.json"))) {
      pluginArgs.add("policy=" + dir.resolve("policy.json").toUri());
    }
    String[] args = pluginArgs.toArray(String[]::new);
    if (Files.exists(testFile)) {
      Path library =
          PluginCompiler.compile(work.resolve("main"), 17, Map.of("acme/Main.java", main), false)
              .classes();
      PluginCompiler.Result result =
          PluginCompiler.compile(
              work.resolve("test"),
              17,
              Map.of("acme/Test.java", Files.readString(testFile)),
              List.of(library),
              true,
              args);
      return ruleIdsAtLines(result.glassBox(), "Test.java");
    }
    PluginCompiler.Result result =
        PluginCompiler.compile(work, 17, Map.of("acme/Main.java", main), true, args);
    return ruleIdsAtLines(result.glassBox(), "Main.java");
  }

  /** Findings as {@code RULEID@file:line <message>}, the shared golden-case notation. */
  private static List<String> ruleIdsAtLines(List<PluginCompiler.Finding> findings, String file) {
    return findings.stream()
        .map(finding -> {
          Matcher matcher = RULE_ID.matcher(finding.message());
          if (!matcher.find()) {
            throw new AssertionError("no rule id in " + finding.message());
          }
          return matcher.group(1) + "@" + file + ":" + finding.line() + " " + finding.message();
        })
        .toList();
  }
}
