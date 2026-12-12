/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.lang.reflect.Field;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.editor.hints.ErrorDescription;

import com.macstab.glassbox.golden.GoldenCases;

/**
 * Runs every case of {@code ide/golden/declarations} through {@link DeclarationHint}, the real
 * hints engine, and compares the findings to the case's {@code expected.txt}: the same file, and so
 * the same rule, line and message, as the javac, jdt-fixes and IntelliJ golden tests.
 */
public class GoldenDeclarationsTest extends NbTestCase {

  private static final Pattern RULE_ID = Pattern.compile("\\[(GB\\d{4})]");

  public GoldenDeclarationsTest(String name) {
    super(name);
  }

  public void testGoldenDeclarationCases() throws Exception {
    Path root = Path.of(System.getProperty("glassbox.goldenDeclarations"));
    List<String> failures = new ArrayList<>();
    try (Stream<Path> stream = Files.list(root)) {
      for (Path caseDir : stream.filter(Files::isDirectory).sorted().toList()) {
        String id = caseDir.getFileName().toString();
        List<String> expected =
            sorted(GoldenCases.expected(caseDir.resolve("expected.txt"), "netbeans"));
        List<String> actual;
        try {
          actual = sorted(actual(id, caseDir));
        } catch (AssertionError e) {
          throw new AssertionError(id + ": " + e.getMessage(), e);
        }
        if (!expected.equals(actual)) {
          failures.add(id + ":\n  expected " + expected + "\n  actual   " + actual);
        }
      }
    }
    if (!failures.isEmpty()) {
      fail(String.join("\n", failures));
    }
  }

  /** The findings in the main code and, where the case has one, in its test. */
  private List<String> actual(String id, Path caseDir) throws Exception {
    String main = Files.readString(caseDir.resolve("Main.java"));
    Path testFile = caseDir.resolve("Test.java");
    Path policy = caseDir.resolve("policy.json");
    String policyText = Files.exists(policy) ? Files.readString(policy) : null;

    // The main code as the project's own source, as the real build checks it.
    HintTest mainRun = HintTest.create(); // bootstraps the filesystem FileUtil.toFileObject needs
    URL annotations = LibraryJar.compile(getWorkDir().toPath().resolve(id), annotations());
    mainRun.classpath(annotations).input("src/main/java/acme/Main.java", main);
    List<String> result = new ArrayList<>(findings(mainRun, policyText, "Main.java"));
    if (Files.exists(testFile)) {
      // As in the real build, the main code is a library of the test compilation.
      HintTest testRun = HintTest.create();
      URL library =
          LibraryJar.compile(
              getWorkDir().toPath().resolve(id + "-test"),
              withAnnotations(Map.of("acme/Main.java", main)));
      testRun.classpath(library).input("src/test/java/acme/Test.java", Files.readString(testFile));
      result.addAll(findings(testRun, policyText, "Test.java"));
    }
    return result;
  }

  private static List<String> findings(HintTest test, String policy, String file) throws Exception {
    if (policy != null) {
      test.input("build/glassbox/policy.json", policy, false);
    }
    HintTest.HintOutput output = test.run(DeclarationHint.class);
    Field errors = HintTest.HintOutput.class.getDeclaredField("errors");
    errors.setAccessible(true);
    List<String> result = new ArrayList<>();
    for (Object item : (List<?>) errors.get(output)) {
      ErrorDescription error = (ErrorDescription) item;
      if (!error.getFile().getNameExt().equals(file)) {
        continue;
      }
      Matcher matcher = RULE_ID.matcher(error.getDescription());
      if (!matcher.find()) {
        throw new AssertionError("no rule id in " + error.getDescription());
      }
      String text = error.getFile().asText();
      int line = 1;
      for (int i = 0, end = error.getRange().getBegin().getOffset(); i < end; i++) {
        if (text.charAt(i) == '\n') {
          line++;
        }
      }
      result.add(matcher.group(1) + "@" + file + ":" + line + " " + error.getDescription());
    }
    return result;
  }

  /** The sources of the real annotations: the stubs of the other tests lack attributes. */
  private static Map<String, String> annotations() throws Exception {
    Path repo =
        Path.of(System.getProperty("glassbox.goldenDeclarations"))
            .getParent()
            .getParent()
            .getParent();
    Map<String, String> sources = new TreeMap<>();
    for (String type :
        List.of(
            "glassbox-annotation/com/macstab/glassbox/GlassBox",
            "glassbox-annotation/com/macstab/glassbox/GlassBoxAudit",
            "glassbox-api/com/macstab/glassbox/api/GlassBoxFor",
            "glassbox-api/com/macstab/glassbox/api/Visibility",
            "glassbox-api/com/macstab/glassbox/api/Conflict",
            "glassbox-api/com/macstab/glassbox/api/Access")) {
      String module = type.substring(0, type.indexOf('/'));
      String name = type.substring(type.indexOf('/') + 1);
      sources.put(
          name + ".java",
          Files.readString(repo.resolve(module + "/src/main/java/" + name + ".java")));
    }
    return sources;
  }

  private static Map<String, String> withAnnotations(Map<String, String> sources) throws Exception {
    Map<String, String> all = new TreeMap<>(annotations());
    all.putAll(sources);
    return all;
  }

  private static List<String> sorted(List<String> values) {
    List<String> copy = new ArrayList<>(values);
    Collections.sort(copy);
    return copy;
  }
}
