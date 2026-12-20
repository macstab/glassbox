/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;

/**
 * The declaration inspection names the element of each finding as the javac plugin does, and leaves
 * a declaration alone whose values it cannot read.
 */
public class DeclarationTargetTest extends GlassBoxTestCase {

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(new DeclarationInspection());
  }

  public void testAFieldOfAPrimitiveTypeIsNotAClassType() {
    List<String> problems =
        problems(
            """
            package com.acme;
            import com.macstab.glassbox.api.GlassBoxFor;
            class CountTest {
              @GlassBoxFor(methods = "reset", reason = "r") int count;
              void local() {
                class Local { @GlassBoxFor(methods = "reset", reason = "r") int inLocal; }
              }
            }
            """);

    assertTrue(
        problems.toString(),
        problems.contains("[GB0204] com.acme.CountTest.count: " + notAClass()));
    // A local class has no qualified name: the variable is named alone.
    assertTrue(problems.toString(), problems.contains("[GB0204] inLocal: " + notAClass()));
  }

  public void testATypeNameThatIsNotOnTheClasspathIsNamedOnTheTestClass() {
    List<String> problems =
        problems(
            """
            package com.acme;
            import com.macstab.glassbox.api.GlassBoxFor;
            @GlassBoxFor(typeName = "com.acme.Missing", methods = "reset", reason = "r")
            class CountTest {}
            """);

    assertEquals(
        problems.toString(),
        1,
        problems.stream()
            .filter(p -> p.startsWith("[GB0204] com.acme.CountTest: ") && p.contains("Missing"))
            .count());
  }

  public void testADeclarationWithoutATargetNeedsOne() {
    List<String> problems =
        problems(
            """
            package com.acme;
            import com.macstab.glassbox.api.GlassBoxFor;
            @GlassBoxFor(methods = "reset", reason = "r")
            class CountTest {
              void local() {
                @GlassBoxFor(methods = "reset", reason = "r") class Local {}
              }
              java.util.List<@GlassBoxFor(methods = "reset", reason = "r") String> names;
              @GlassBoxFor(methods = "reset", reason = "r") void method() {}
            }
            """);

    List<String> needsTarget = problems.stream().filter(p -> p.startsWith("[GB0103]")).toList();
    assertEquals(problems.toString(), 4, needsTarget.size());
    assertTrue(problems.toString(), needsTarget.get(0).startsWith("[GB0103] com.acme.CountTest: "));
    // A local class, a type use and a method: the annotation stands for the element.
    String annotation = "[GB0103] " + com.macstab.glassbox.rules.TestCodeMessages.ANNOTATION + ": ";
    assertTrue(problems.toString(), needsTarget.get(1).startsWith(annotation));
    assertTrue(problems.toString(), needsTarget.get(2).startsWith(annotation));
    assertTrue(problems.toString(), needsTarget.get(3).startsWith(annotation));
  }

  public void testAValueThatIsLiteralButNotReadableIsReported() {
    List<String> problems =
        problems(
            """
            package com.acme;
            import com.acme.sdk.Client;
            import com.macstab.glassbox.api.GlassBoxFor;
            class ClientTest {
              @GlassBoxFor(methods = {1}, reason = "r") Client client;
            }
            """);

    assertTrue(problems.toString(), problems.stream().anyMatch(p -> p.startsWith("[GB0205]")));
  }

  public void testAnAuditWhoseValuesCannotBeReadIsNotReportedAsMissing() {
    policy("{\"requiredAudit\": [\"risk\"]}");
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        import com.macstab.glassbox.GlassBoxAudit;
        class Calc {
          static int risk = 2;
          @GlassBoxAudit(risk = risk) @GlassBox("why") private int read;
          @GlassBox("why") private int missing;
        }
        """);

    List<String> audits =
        myFixture.doHighlighting().stream()
            .map(HighlightInfo::getDescription)
            .filter(d -> d != null && d.startsWith("[GB0108]"))
            .toList();

    assertEquals(audits.toString(), 1, audits.size());
    assertTrue(audits.toString(), audits.get(0).contains("missing"));
  }

  private List<String> problems(String source) {
    String name = source.substring(source.indexOf("class ") + 6).split("\\W")[0];
    String path = "test/com/acme/" + name + ".java";
    myFixture.addFileToProject(path, source);
    myFixture.configureFromTempProjectFile(path);
    // In source order.
    return myFixture.doHighlighting().stream()
        .sorted(java.util.Comparator.comparingInt(HighlightInfo::getStartOffset))
        .map(HighlightInfo::getDescription)
        .filter(d -> d != null && d.startsWith("[GB"))
        .toList();
  }

  private static String notAClass() {
    return com.macstab.glassbox.rules.TestCodeMessages.notAClassType("int");
  }
}
