/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Runs every case of {@code ide/golden/attributes} through "Add missing GlassBox attributes" on the
 * first {@code @GlassBox} of its {@code Input.java}, under the case's {@code policy.json} if it has
 * one, and compares the result to its {@code Expected.java}. One data format, shared with the
 * jdt-fixes golden test.
 */
public class GoldenAttributesTest extends GlassBoxTestCase {

  private static final String FIX = "Add missing GlassBox attributes";

  public void testGoldenAttributeCases() throws IOException {
    myFixture.enableInspections(new DeclarationInspection());
    Path root = Path.of(System.getProperty("glassbox.goldenAttributes"));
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

  /** Isolates a case in a package of its own, as the reflection cases do. */
  private void checkCase(String id, Path caseDir) throws IOException {
    String pkg = "com.acme." + id.replace('-', '_');
    Path policy = caseDir.resolve("policy.json");
    policy(Files.exists(policy) ? Files.readString(policy) : "{}");
    String path = pkg.replace('.', '/') + "/Calc.java";
    myFixture.addFileToProject(
        path, Files.readString(caseDir.resolve("Input.java")).replace("com.acme", pkg));
    myFixture.configureFromTempProjectFile(path);
    moveCaretTo("@GlassBox");

    myFixture.launchAction(intention(FIX));

    assertEquals(
        id,
        normalize(Files.readString(caseDir.resolve("Expected.java"))),
        normalize(myFixture.getFile().getText()));
  }

  private static String normalize(String text) {
    return text.replaceAll("package\\s+[\\w.]+;", "").replaceAll("\\s+", " ").strip();
  }
}
