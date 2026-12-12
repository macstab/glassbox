/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Runs every case of {@code ide/golden/reflection} through the "Replace reflection with direct
 * access" intention and compares the rewritten test source to the case's {@code Expected.java}, and
 * the opened declarations to its {@code expected-openings.txt}. A case may bring the project's
 * {@code policy.json} and a {@code Calc.java} of its own. One data format, shared with the
 * jdt-fixes golden test.
 */
public class GoldenReflectionTest extends GlassBoxTestCase {

  private static final String ACTION = "Replace reflection with direct access";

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

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
          public static Object getField(Object target, String name) { return null; }
          public static <T> T invokeMethod(Object target, String name, Object... args) { return null; }
        }
        """);
    myFixture.addClass(
        """
        package org.powermock.reflect;
        public class Whitebox {
          public static void setInternalState(Object target, String name, Object value) {}
        }
        """);
  }

  public void testGoldenReflectionCases() throws IOException {
    Path root = Path.of(System.getProperty("glassbox.goldenReflection"));
    List<String> failures = new ArrayList<>();
    try (Stream<Path> stream = Files.list(root)) {
      for (Path caseDir : stream.filter(Files::isDirectory).sorted().toList()) {
        String id = caseDir.getFileName().toString();
        try {
          checkCase(id, caseDir);
        } catch (AssertionError e) {
          failures.add(id + ": " + e.getMessage());
        }
      }
    }
    if (!failures.isEmpty()) {
      fail(String.join("\n", failures));
    }
  }

  /**
   * Isolates a case within the one fixture session: {@code com.acme} is renamed to {@code
   * com.acme.<id>} on the fly, since every case reuses the same {@code Calc}/{@code CalcTest} names
   * as the existing tests do.
   */
  private void checkCase(String id, Path caseDir) throws IOException {
    String pkg = "com.acme." + id.replace('-', '_');
    String input = rename(Files.readString(caseDir.resolve("Input.java")), pkg);
    String expectedTest = Files.readString(caseDir.resolve("Expected.java"));
    List<String> expectedOpenings = Files.readAllLines(caseDir.resolve("expected-openings.txt"));

    // Optional per case: the project's policy and a main class of its own.
    Path policy = caseDir.resolve("policy.json");
    policy(Files.exists(policy) ? rename(Files.readString(policy), pkg) : "{}");
    Path calc = caseDir.resolve("Calc.java");
    String main = Files.exists(calc) ? Files.readString(calc) : CALC;
    myFixture.addFileToProject(pkg.replace('.', '/') + "/Calc.java", rename(main, pkg));
    String path = "test/" + pkg.replace('.', '/') + "/CalcTest.java";
    myFixture.addFileToProject(path, input);
    myFixture.configureFromTempProjectFile(path);
    moveCaretTo(marker(id, input));

    assertTrue(id + ": no '" + ACTION + "' intention", hasIntention(ACTION));
    myFixture.launchAction(intention(ACTION));
    String resultTest = myFixture.getFile().getText();

    assertEquals(id, normalize(expectedTest), normalize(resultTest));
    String opened = text(pkg.replace('.', '/') + "/Calc.java");
    for (String opening : expectedOpenings) {
      if (!opening.isBlank()) {
        assertTrue(
            id + ": " + opening + " not in\n" + opened,
            normalize(opened).contains(normalize(opening)));
      }
    }
  }

  private static String rename(String source, String pkg) {
    return source.replace("com.acme", pkg);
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
    return text.replaceAll("package\\s+[\\w.]+;", "").replaceAll("\\s+", " ").strip();
  }
}
