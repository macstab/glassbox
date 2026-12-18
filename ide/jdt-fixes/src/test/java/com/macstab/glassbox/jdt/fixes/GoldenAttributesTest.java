/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;

/**
 * Runs every case of {@code ide/golden/attributes} through {@link
 * GlassBoxFixes#forMissingAttributes} at the case's first {@code @GlassBox}, under the case's
 * {@code policy.json} if it has one, and compares the main class to its {@code Expected.java}. One
 * data format, shared with the IntelliJ golden test.
 */
class GoldenAttributesTest {

  @TempDir Path dir;

  static Stream<Path> cases() throws IOException {
    Path root = Path.of(System.getProperty("glassbox.goldenAttributes"));
    try (Stream<Path> stream = Files.list(root)) {
      return stream.filter(Files::isDirectory).sorted().toList().stream();
    }
  }

  @ParameterizedTest
  @MethodSource("cases")
  void matchesTheGoldenCase(Path caseDir) throws IOException {
    String id = caseDir.getFileName().toString();
    String input = Files.readString(caseDir.resolve("Input.java"));
    String expected = Files.readString(caseDir.resolve("Expected.java"));
    Path policyFile = caseDir.resolve("policy.json");
    Policy policy =
        Files.exists(policyFile)
            ? PolicyJson.read(Files.readString(policyFile))
            : Policy.defaults();

    Workspace workspace = new Workspace(dir).main("com/acme/Calc.java", input).parse();
    String main = "main/com/acme/Calc.java";

    List<GlassBoxFixes.Fix> fixes =
        GlassBoxFixes.forMissingAttributes(
            workspace.unit(main), workspace.offset(main, "@GlassBox"), policy);
    assertThat(fixes)
        .as(id)
        .extracting(GlassBoxFixes.Fix::label)
        .containsExactly("Add missing GlassBox attributes");

    assertThat(normalize(workspace.apply(fixes.get(0)).get(main)))
        .as(id)
        .isEqualTo(normalize(expected));
  }

  private static String normalize(String text) {
    return text.replaceAll("\\s+", " ").strip();
  }
}
