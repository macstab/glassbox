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

  public void testGlassBoxForOffersTheConflictsOfTheTestApi() {
    List<String> asAttribute =
        offered(
            """
            import com.macstab.glassbox.api.GlassBoxFor;
            @GlassBoxFor(<caret>) class CalcTest {}
            """);
    List<String> asValue =
        offered(
            """
            import com.macstab.glassbox.api.GlassBoxFor;
            @GlassBoxFor(reason = "why", accept = <caret>) class CalcTest {}
            """);

    assertTrue(asAttribute.toString(), asAttribute.contains("accept = Conflict.OVERRIDE"));
    assertTrue(asValue.toString(), asValue.contains("com.macstab.glassbox.api.Conflict.FRAMEWORK"));
    assertFalse(asValue.toString(), asValue.contains("com.macstab.glassbox.GlassBox.FRAMEWORK"));
  }

  public void testOtherAnnotationsGetNoGlassBoxSuggestions() {
    List<String> strings =
        offered(
            """
            class Calc { @SuppressWarnings(<caret>) int x; }
            """);

    assertFalse(strings.toString(), strings.stream().anyMatch(s -> s.startsWith("accept = ")));
  }

  public void testAnAttributeNameBeingTypedGetsTheWholeAcceptAttribute() {
    List<String> beforeAValue =
        offered(
            """
            import com.macstab.glassbox.GlassBox;
            class Calc { @GlassBox(value = "why", acc<caret> = "x") int x; }
            """);
    List<String> beforeNothing =
        offered(
            """
            import com.macstab.glassbox.GlassBox;
            class Calc { @GlassBox(value = "why", acc<caret> = ) int x; }
            """);

    assertTrue(beforeAValue.toString(), beforeAValue.contains("accept = GlassBox.OVERRIDE"));
    assertTrue(beforeNothing.toString(), beforeNothing.contains("accept = GlassBox.OVERRIDE"));
  }

  public void testAcceptIsNotOfferedTwiceNorOnTheAudit() {
    List<String> declared =
        offered(
            """
            import com.macstab.glassbox.GlassBox;
            class Calc { @GlassBox(value = "why", accept = GlassBox.OVERRIDE, <caret>) int x; }
            """);
    List<String> audit =
        offered(
            """
            import com.macstab.glassbox.GlassBoxAudit;
            class Calc { @GlassBoxAudit(<caret>) int x; }
            """);
    List<String> auditAccept =
        offered(
            """
            import com.macstab.glassbox.GlassBoxAudit;
            class Calc { @GlassBoxAudit(accept = <caret>) int x; }
            """);

    assertFalse(declared.toString(), declared.stream().anyMatch(s -> s.startsWith("accept = ")));
    assertFalse(audit.toString(), audit.stream().anyMatch(s -> s.startsWith("accept = ")));
    assertFalse(auditAccept.toString(), auditAccept.stream().anyMatch(s -> s.contains("OVERRIDE")));
  }

  public void testTheRisksAreOfferedOnTheAuditOnly() {
    List<String> strings =
        offered(
            """
            import com.macstab.glassbox.GlassBox;
            class Calc { @GlassBox(value = "why", risk = <caret>) int x; }
            """);

    assertFalse(strings.toString(), strings.stream().anyMatch(s -> s.contains("GlassBoxAudit.")));
  }

  public void testVersionsAreOfferedForUntilOnly() {
    policy("{\"projectVersion\": \"1.2.0-SNAPSHOT\"}");
    List<String> reason =
        offered(
            """
            import com.macstab.glassbox.GlassBox;
            class Calc { @GlassBox(value = "<caret>") int x; }
            """);
    List<String> glassBoxFor =
        offered(
            """
            import com.macstab.glassbox.api.GlassBoxFor;
            @GlassBoxFor(reason = "<caret>") class CalcTest {}
            """);

    assertFalse(reason.toString(), reason.contains("1.3.0"));
    assertFalse(glassBoxFor.toString(), glassBoxFor.contains("1.3.0"));
  }

  public void testAQualifiedOrOtherValueGetsNoGlassBoxSuggestions() {
    List<String> qualified =
        offered(
            """
            import com.macstab.glassbox.GlassBox;
            class Calc { @GlassBox(value = "why", accept = GlassBox.<caret>) int x; }
            """);
    List<String> creation =
        offered(
            """
            import com.macstab.glassbox.GlassBox;
            class Calc { @GlassBox(value = new Str<caret>()) int x; }
            """);

    assertFalse(qualified.toString(), qualified.contains("com.macstab.glassbox.GlassBox.OVERRIDE"));
    assertFalse(creation.toString(), creation.stream().anyMatch(s -> s.startsWith("accept = ")));
    assertFalse(creation.toString(), creation.contains("com.macstab.glassbox.GlassBox.OVERRIDE"));
  }

  public void testAValueWithoutAPairGetsTheWholeAcceptAttribute() {
    List<String> strings =
        offered(
            """
            import com.macstab.glassbox.GlassBox;
            class Calc { @GlassBox("why" <caret>) int x; }
            """);

    assertTrue(strings.toString(), strings.contains("accept = GlassBox.OVERRIDE"));
  }

  public void testTheAuditIsOfferedOnTheHeaderOfAClassAndOfAMethodWithoutBody() {
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        abstract class Calc {
          @GlassBox("why") static class <caret>Inner { /*body*/ }
          @GlassBox("why") abstract void step();
        }
        @GlassBox("why") class Unfinished
        """);

    assertTrue(hasIntention("Add @GlassBoxAudit"));
    moveCaretTo("/*body*/");
    assertFalse(hasIntention("Add @GlassBoxAudit"));
    moveCaretTo("step");
    assertTrue(hasIntention("Add @GlassBoxAudit"));
    moveCaretTo("Unfinished");
    assertTrue(hasIntention("Add @GlassBoxAudit"));
  }

  public void testTheAuditIsNotOfferedInAnAnonymousClassAndItsFixLeavesOneAlone() {
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        class Calc {
          @GlassBox("why") Object state = new Object() { /*anonymous*/ };
        }
        """);
    moveCaretTo("/*anonymous*/");

    assertFalse(hasIntention("Add @GlassBoxAudit"));
    var anonymous =
        com.intellij.psi.util.PsiTreeUtil.findChildOfType(
            myFixture.getFile(), com.intellij.psi.PsiAnonymousClass.class);
    var command =
        new AddAuditAction(anonymous)
            .perform(
                com.intellij.modcommand.ActionContext.from(
                    myFixture.getEditor(), myFixture.getFile()));
    assertTrue(command.toString(), command.isEmpty());
  }

  /** Completes at the caret and returns every lookup string of every suggestion. */
  private List<String> offered(String source) {
    myFixture.configureByText("Calc.java", source);
    var elements = myFixture.completeBasic();
    if (elements == null) {
      return List.of();
    }
    return java.util.Arrays.stream(elements)
        .flatMap(element -> element.getAllLookupStrings().stream())
        .toList();
  }
}
