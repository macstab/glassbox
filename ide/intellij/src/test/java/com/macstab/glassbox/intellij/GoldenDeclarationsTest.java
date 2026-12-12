/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;

/**
 * Runs every case of {@code ide/golden/declarations} through {@link DeclarationInspection} and
 * {@link TestApiInMainInspection} and compares the findings to the {@code intellij:} line of the
 * case's {@code expected.txt}. One data format, shared with the javac and the jdt-fixes golden
 * tests.
 */
public class GoldenDeclarationsTest extends GlassBoxTestCase {

  private static final Pattern RULE_ID = Pattern.compile("\\[(GB\\d{4})]");

  public void testGoldenDeclarationCases() throws IOException {
    myFixture.enableInspections(new DeclarationInspection(), new TestApiInMainInspection());
    Path root = Path.of(System.getProperty("glassbox.goldenDeclarations"));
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

  private void checkCase(String id, Path caseDir) throws IOException {
    List<String> expected = GoldenCases.expected(caseDir.resolve("expected.txt"), "intellij");
    Path policy = caseDir.resolve("policy.json");
    policy(Files.exists(policy) ? Files.readString(policy) : "{}");
    String main = Files.readString(caseDir.resolve("Main.java"));
    myFixture.addFileToProject("acme/" + id + "/Main.java", main);
    Path testFile = caseDir.resolve("Test.java");
    boolean hasTest = Files.exists(testFile);
    String focusPath = "acme/" + id + "/Main.java";
    String file = "Main.java";
    if (hasTest) {
      focusPath = "test/acme/" + id + "/Test.java";
      file = "Test.java";
      myFixture.addFileToProject(focusPath, Files.readString(testFile));
    }
    myFixture.configureFromTempProjectFile(focusPath);

    List<String> actual = new ArrayList<>();
    for (HighlightInfo info : myFixture.doHighlighting(HighlightSeverity.WEAK_WARNING)) {
      String description = info.getDescription();
      if (description == null) {
        continue;
      }
      Matcher matcher = RULE_ID.matcher(description);
      if (!matcher.find()) {
        continue;
      }
      int line = myFixture.getEditor().getDocument().getLineNumber(info.getStartOffset()) + 1;
      actual.add(matcher.group(1) + "@" + file + ":" + line + " " + description);
    }
    assertEquals(id, String.join("\n", sorted(expected)), String.join("\n", sorted(actual)));
  }

  private static List<String> sorted(List<String> values) {
    List<String> copy = new ArrayList<>(values);
    copy.sort(String::compareTo);
    return copy;
  }
}
