/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.macstab.glassbox.golden.GoldenCases;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;

/**
 * Runs every case of {@code ide/golden/declarations} through {@link DeclarationChecks} on the
 * Eclipse DOM and compares its findings to the {@code jdt:} line of the case's {@code
 * expected.txt}. One data format, shared with the javac and the IntelliJ golden tests.
 */
class GoldenDeclarationsTest {

  private static final Pattern RULE_ID = Pattern.compile("\\[(GB\\d{4})]");

  @TempDir Path dir;

  static Stream<Path> cases() throws IOException {
    Path root = Path.of(System.getProperty("glassbox.goldenDeclarations"));
    try (Stream<Path> stream = Files.list(root)) {
      return stream.filter(Files::isDirectory).sorted().toList().stream();
    }
  }

  @ParameterizedTest
  @MethodSource("cases")
  void matchesTheGoldenCase(Path caseDir) throws IOException {
    String id = caseDir.getFileName().toString();
    List<String> expected = GoldenCases.expected(caseDir.resolve("expected.txt"), "jdt");
    Path testFile = caseDir.resolve("Test.java");
    boolean hasTest = Files.exists(testFile);

    Workspace workspace =
        new Workspace(dir).main("acme/Main.java", Files.readString(caseDir.resolve("Main.java")));
    if (hasTest) {
      workspace.test("acme/Test.java", Files.readString(testFile));
    }
    workspace.parse();
    Path policyFile = caseDir.resolve("policy.json");
    Policy policy =
        Files.exists(policyFile)
            ? PolicyJson.read(Files.readString(policyFile))
            : Policy.defaults();

    List<String> actual =
        new ArrayList<>(problemsOf(workspace, "main/acme/Main.java", false, policy));
    if (hasTest) {
      actual.addAll(problemsOf(workspace, "test/acme/Test.java", true, policy));
    }
    assertThat(actual).as(id).containsExactlyInAnyOrderElementsOf(expected);
  }

  private static List<String> problemsOf(
      Workspace workspace, String path, boolean test, Policy policy) {
    CompilationUnit unit = workspace.unit(path);
    String file = path.substring(path.lastIndexOf('/') + 1);
    List<String> lines = new ArrayList<>();
    for (DeclarationChecks.Problem problem :
        DeclarationChecks.check(unit, test, workspace, policy)) {
      Matcher matcher = RULE_ID.matcher(problem.message());
      if (!matcher.find()) {
        throw new AssertionError("no rule id in " + problem.message());
      }
      lines.add(
          matcher.group(1)
              + "@"
              + file
              + ":"
              + unit.getLineNumber(problem.start())
              + " "
              + problem.message());
    }
    return lines;
  }
}
