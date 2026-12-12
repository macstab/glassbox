/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.template.impl.TemplateManagerImpl;
import com.intellij.codeInsight.template.impl.TemplateState;
import com.intellij.openapi.command.WriteCommandAction;

/**
 * Completion inside GlassBox's annotations (accept, risk, until) and the optional audit on an
 * opened element.
 */
public class AnnotationArgumentTest extends GlassBoxTestCase {

  public void testUntilOffersTheReleaseTheNextMinorAndTheNextMajor() {
    policy("{\"projectVersion\": \"1.2.0-SNAPSHOT\"}");
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox(value = "why", until = "<caret>") int x; }
        """);

    myFixture.completeBasic();

    // Java also offers file names and words for a string: ours come with it.
    assertTrue(myFixture.getLookupElementStrings().containsAll(List.of("1.2.0", "1.3.0", "2.0.0")));
  }

  public void testUntilTakesTheVersionFromTheFileBesideThePolicy() {
    policy("{\"projectVersion\": \"1.2.0-SNAPSHOT\"}");
    write("build/glassbox/project.version", "2.5.0-SNAPSHOT\n");
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox(value = "why", until = "<caret>") int x; }
        """);

    myFixture.completeBasic();

    List<String> strings = myFixture.getLookupElementStrings();
    assertTrue(strings.toString(), strings.containsAll(List.of("2.5.0", "2.6.0", "3.0.0")));
    assertFalse(strings.toString(), strings.contains("1.2.0"));
  }

  public void testAcceptOffersTheConflictsAndImportsTheType() {
    myFixture.configureByText(
        "Calc.java",
        """
        class Calc { @com.macstab.glassbox.GlassBox(value = "why", accept = <caret>) int x; }
        """);

    myFixture.completeBasic();
    List<String> strings = myFixture.getLookupElementStrings();

    assertNotNull(strings);
    assertTrue(strings.toString(), strings.contains("com.macstab.glassbox.GlassBox.OVERRIDE"));
    assertTrue(strings.toString(), strings.contains("com.macstab.glassbox.GlassBox.FRAMEWORK"));
  }

  public void testChoosingAConflictWritesItShortened() {
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox(value = "why", accept = <caret>) int x; }
        """);

    myFixture.completeBasic();
    var element =
        java.util.Arrays.stream(myFixture.getLookupElements())
            .filter(e -> e.getAllLookupStrings().contains("FRAMEWORK"))
            .findFirst()
            .orElseThrow();
    myFixture.getLookup().setCurrentItem(element);
    myFixture.finishLookup(com.intellij.codeInsight.lookup.Lookup.NORMAL_SELECT_CHAR);

    assertTrue(
        myFixture.getFile().getText(),
        myFixture.getFile().getText().contains("accept = GlassBox.FRAMEWORK"));
  }

  public void testAcceptIsOfferedAsAWholeAttributeWhereNoneIsDeclared() {
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox(value = "why", <caret>) int x; }
        """);

    myFixture.completeBasic();
    var strings =
        java.util.Arrays.stream(myFixture.getLookupElements())
            .map(e -> e.getAllLookupStrings().toString())
            .toList();

    assertTrue(
        strings.toString(),
        strings.stream().anyMatch(s -> s.contains("accept = GlassBox.OVERRIDE")));
  }

  public void testAuditOffersTheRisks() {
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBoxAudit;
        class Calc { @GlassBoxAudit(risk = <caret>) int x; }
        """);

    myFixture.completeBasic();
    var strings =
        java.util.Arrays.stream(myFixture.getLookupElements())
            .map(e -> e.getAllLookupStrings().toString())
            .toList();

    assertTrue(
        strings.toString(), strings.stream().anyMatch(s -> s.contains("GlassBoxAudit.HIGH")));
  }

  public void testTheAuditIsAnIntentionOnAnOpenedElementWithTheTicketToFill() {
    TemplateManagerImpl.setTemplateTesting(getTestRootDisposable());
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        class Calc {
          @GlassBox("why") private int <caret>state;
        }
        """);

    myFixture.launchAction(intention("Add @GlassBoxAudit"));

    String text = myFixture.getEditor().getDocument().getText();
    assertTrue(
        text,
        text.replaceAll("\\s+", " ")
            .contains("@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"\") @GlassBox"));
    assertTrue(text, text.contains("import com.macstab.glassbox.GlassBoxAudit;"));
    TemplateState template = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
    assertNotNull(template);
    WriteCommandAction.runWriteCommandAction(getProject(), () -> template.gotoEnd(false));
  }

  public void testTheAuditIsNotOfferedWhereItDoesNotApply() {
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        import com.macstab.glassbox.GlassBoxAudit;
        class Calc {
          private int <caret>plain;
          @GlassBoxAudit(risk = 2) @GlassBox("why") private int audited;
          @GlassBox("why") private void step() { int inBody = 1; }
        }
        """);

    assertFalse(hasIntention("Add @GlassBoxAudit"));
    moveCaretTo("audited");
    assertFalse(hasIntention("Add @GlassBoxAudit"));
    moveCaretTo("inBody");
    assertFalse(hasIntention("Add @GlassBoxAudit"));
  }

  public void testTheAuditIsNotOfferedInTestCode() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class CalcTest {
          @GlassBox("why") private int state;
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("state");

    assertFalse(hasIntention("Add @GlassBoxAudit"));
  }

  public void testAMissingAuditIsReportedWithTheFixToAddIt() {
    policy("{\"requiredAudit\": [\"risk\", \"ticket\"]}");
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        class Calc {
          @GlassBox("why") private int <caret>state;
        }
        """);

    var infos =
        myFixture.doHighlighting().stream()
            .filter(info -> info.getDescription() != null)
            .filter(info -> info.getDescription().startsWith("[GB0108]"))
            .toList();

    assertEquals(infos.toString(), 1, infos.size());
    var fixes = new java.util.ArrayList<String>();
    infos
        .get(0)
        .findRegisteredQuickFix((descriptor, range) -> {
          fixes.add(descriptor.getAction().getFamilyName());
          return null;
        });
    assertTrue(fixes.toString(), fixes.contains("Add @GlassBoxAudit"));
  }
}
