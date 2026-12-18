/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;

/**
 * Runs every case of {@code ide/golden/reflection} through {@link GlassBoxFixes#forReflection} on
 * the Eclipse DOM and compares the rewritten test source to the case's {@code Expected.java}, and
 * the opened declarations to its {@code expected-openings.txt}. A case may bring its own main class
 * ({@code Calc.java}) and the project's policy ({@code policy.json}). One data format, shared with
 * the IntelliJ golden test.
 */
class GoldenReflectionTest {

  /** The main class every case opens members of; the same shape the existing tests use. */
  private static final String CALC =
      """
      package com.acme;
      public class Calc {
        private int state;
        private static int created;
        private Calc(int state) { this.state = state; }
        public Calc() {}
        private int twice(int value) { return 2 * value; }
        private int twice(String value) { return 2; }
        private static String name() { return "calc"; }
        private static class Rate { private Rate() {} }
        private enum Mode { FAST, SAFE }
      }
      """;

  private static final String SPRING =
      """
      package org.springframework.test.util;
      public abstract class ReflectionTestUtils {
        public static void setField(Object target, String name, Object value) {}
        public static Object getField(Object target, String name) { return null; }
        public static <T> T invokeMethod(Object target, String name, Object... args) { return null; }
      }
      """;

  private static final String WHITEBOX =
      """
      package org.powermock.reflect;
      public class Whitebox {
        public static void setInternalState(Object target, String name, Object value) {}
      }
      """;

  /** The reflective call that marks where the rewrite applies, earliest match first. */
  private static final List<String> MARKERS =
      List.of(
          "setInternalState",
          "setField",
          "getField",
          "invokeMethod",
          "getDeclaredField",
          "getDeclaredMethod",
          "getDeclaredConstructor",
          "forName(");

  @TempDir Path dir;

  static Stream<Path> cases() throws IOException {
    Path root = Path.of(System.getProperty("glassbox.goldenReflection"));
    try (Stream<Path> stream = Files.list(root)) {
      return stream.filter(Files::isDirectory).sorted().toList().stream();
    }
  }

  @ParameterizedTest
  @MethodSource("cases")
  void matchesTheGoldenCase(Path caseDir) throws IOException {
    String id = caseDir.getFileName().toString();
    String input = Files.readString(caseDir.resolve("Input.java"));
    String expectedTest = Files.readString(caseDir.resolve("Expected.java"));
    List<String> expectedOpenings = Files.readAllLines(caseDir.resolve("expected-openings.txt"));
    // Optional: the case's own main class, and the policy the build wrote.
    Path ownCalc = caseDir.resolve("Calc.java");
    String calc = Files.exists(ownCalc) ? Files.readString(ownCalc) : CALC;
    Path policy = caseDir.resolve("policy.json");

    Workspace workspace =
        new Workspace(dir)
            .policy(
                Files.exists(policy)
                    ? PolicyJson.read(Files.readString(policy))
                    : Policy.defaults())
            .main("com/acme/Calc.java", calc)
            .test("org/springframework/test/util/ReflectionTestUtils.java", SPRING)
            .test("org/powermock/reflect/Whitebox.java", WHITEBOX)
            .test("com/acme/CalcTest.java", input)
            .parse();
    String test = "test/com/acme/CalcTest.java";
    int offset = workspace.offset(test, marker(id, input));

    List<GlassBoxFixes.Fix> fixes =
        GlassBoxFixes.forReflection(
            workspace.unit(test), workspace.source(test), offset, workspace);
    assertThat(fixes).as(id).hasSize(1);
    Map<String, String> result = workspace.apply(fixes.get(0));

    assertThat(normalize(result.getOrDefault(test, input)))
        .as(id)
        .isEqualTo(normalize(expectedTest));
    String main = result.getOrDefault("main/com/acme/Calc.java", calc);
    for (String opening : expectedOpenings) {
      if (!opening.isBlank()) {
        assertThat(normalize(main)).as(id + ": " + opening).contains(normalize(opening));
      }
    }
  }

  private static String marker(String id, String input) {
    for (String candidate : MARKERS) {
      if (input.contains(candidate)) {
        return candidate;
      }
    }
    throw new AssertionError("no known reflection marker in " + id);
  }

  private static String normalize(String text) {
    return text.replaceAll("\\s+", " ").strip();
  }
}
