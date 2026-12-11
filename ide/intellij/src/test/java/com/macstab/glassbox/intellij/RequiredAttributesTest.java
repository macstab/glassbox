/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.codeInsight.template.impl.TemplateManagerImpl;
import com.intellij.codeInsight.template.impl.TemplateState;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.command.WriteCommandAction;

/**
 * A new declaration carries what the build will require of it, as empty placeholders to fill: the
 * reason and the expiry the policy requires, and {@code accept} with a reason for a conflict the
 * opening causes. "Add missing GlassBox attributes" completes an existing one.
 */
public class RequiredAttributesTest extends GlassBoxTestCase {

  private static final String STRICT = "{\"requiredAttributes\": [\"value\", \"until\"]}";

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  public void testTheAccessFixInsertsThePlaceholdersThePolicyRequires() {
    policy(STRICT);
    myFixture.addClass("package com.acme; public class Calc { private int state; }");

    open("Open 'Calc.state' for tests with @GlassBox", "calc.state", "state;");

    assertContains(
        "com/acme/Calc.java", "@GlassBox(value = \"\", until = \"\") private int state;");
  }

  public void testTheNarrowerFixKeepsItsRestriction() {
    policy(STRICT);
    myFixture.addClass("package com.acme; public class Calc { private int state; }");

    open("Open 'Calc.state' only for CalcTest with @GlassBox", "calc.state", "state;");

    assertContains(
        "com/acme/Calc.java",
        "@GlassBox(value = \"\", testClasses = \"CalcTest\", until = \"\") private int state;");
  }

  public void testAFrameworkAnnotationOnTheClassIsAccepted() {
    policy("{\"frameworkPackages\": [\"com.acme.Managed\"]}");
    myFixture.addClass("package com.acme; public @interface Managed {}");
    myFixture.addClass("package com.acme; @Managed public class Calc { private int state; }");

    open("Open 'Calc.state' for tests with @GlassBox", "calc.state", "state;");

    assertContains(
        "com/acme/Calc.java",
        "@GlassBox(value = \"\", accept = GlassBox.FRAMEWORK) private int state;");
  }

  public void testAnOverridingSubclassIsNeverAcceptedOnItsOwn() {
    myFixture.addClass(
        """
        package com.acme;
        public class Calc {
          private int twice(int value) { return 2 * value; }
          private final int thrice(int value) { return 3 * value; }
          int quadruple(int value) { return twice(twice(value)); }
        }
        """);
    myFixture.addClass(
        "package com.acme; class FastCalc extends Calc { int twice(int value) { return value; } }");
    myFixture.addFileToProject(
        "test/com/acme/FakeCalc.java",
        "package com.acme; class FakeCalc extends Calc { int twice(int value) { return 0; } }");

    open("Open 'Calc.twice()' for tests with @GlassBox", "calc.twice(1)", "twice(1)");
    open("Open 'Calc.thrice()' for tests with @GlassBox", "calc.thrice(1)", "thrice(1)");

    assertContains("com/acme/Calc.java", "@GlassBox(\"\") private int twice");
    assertContains("com/acme/Calc.java", "@GlassBox(\"\") private final int thrice");
    assertFalse(text("com/acme/Calc.java"), text("com/acme/Calc.java").contains("accept"));
  }

  public void testANewGlassBoxForStartsATemplateWithTheCaretBetweenTheQuotesOfTheReason() {
    TemplateManagerImpl.setTemplateTesting(getTestRootDisposable());

    open("Open 'Client.reset()' for this test class with @GlassBoxFor", "client.reset()", "reset");

    String text = myFixture.getEditor().getDocument().getText();
    assertTrue(text, text.contains("@GlassBoxFor(methods = \"reset\", reason = \"\")"));
    TemplateState template = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
    assertNotNull(text, template);
    assertEquals(text, text.indexOf("reason = \"") + "reason = \"".length(), caret());
    finish(template);
  }

  public void testANewGlassBoxLeavesTheCaretBetweenTheQuotesOfTheReasonInItsFile() {
    myFixture.addClass("package com.acme; public class Calc { private int state; }");

    open("Open 'Calc.state' for tests with @GlassBox", "calc.state", "state;");

    assertContains("com/acme/Calc.java", "@GlassBox(\"\") private int state;");
    // The declaration is in another file than the fix was invoked in: the editor follows it.
    var editor =
        com.intellij
            .openapi
            .fileEditor
            .FileEditorManager
            .getInstance(getProject())
            .getSelectedTextEditor();
    assertNotNull(editor);
    String text = editor.getDocument().getText();
    assertTrue(text, text.contains("@GlassBox(\"\")"));
    assertEquals(
        text,
        text.indexOf("@GlassBox(\"") + "@GlassBox(\"".length(),
        editor.getCaretModel().getOffset());
  }

  /**
   * A blank reason is an error in the editor as in the build: the inspection shows what the rules
   * report. The rules of this base report it only where a conflict or the policy requires a reason;
   * once the build rejects every blank reason, this test checks it for the default policy as well.
   */
  public void testABlankReasonIsFlaggedWhereverTheRulesFlagIt() {
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.addFileToProject(
        "com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox("") private int state;
        }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Calc.java");
    com.intellij.psi.PsiAnnotation annotation =
        com.intellij.psi.util.PsiTreeUtil.findChildOfType(
            myFixture.getFile(), com.intellij.psi.PsiAnnotation.class);
    com.intellij.psi.PsiMember member =
        com.intellij.psi.util.PsiTreeUtil.getParentOfType(
            annotation, com.intellij.psi.PsiMember.class);
    com.macstab.glassbox.rules.Diagnostics diagnostics =
        new com.macstab.glassbox.rules.Diagnostics(com.macstab.glassbox.rules.Policy.defaults());
    com.macstab.glassbox.rules.ElementInfo element = OpenedMembers.describe(member);
    com.macstab.glassbox.rules.DeclarationValidator.validate(
        element,
        com.macstab.glassbox.rules.GlassBoxSpec.parse(
            OpenedMembers.values(annotation), element, diagnostics),
        diagnostics);
    boolean rulesFlagIt = diagnostics.all().stream().anyMatch(d -> d.message().contains("reason"));
    if (!rulesFlagIt) {
      return;
    }

    var errors =
        myFixture.doHighlighting(com.intellij.lang.annotation.HighlightSeverity.ERROR).stream()
            .filter(info -> info.getDescription() != null && info.getDescription().contains("[GB"))
            .toList();
    assertFalse(errors.toString(), errors.isEmpty());
  }

  public void testAGlassBoxForNeverAcceptsAnOverrideOnItsOwnEither() {
    open("Open 'Client.reset()' for this test class with @GlassBoxFor", "client.reset()", "reset");

    assertFalse(myFixture.getFile().getText().contains("accept"));
  }

  public void testAGlassBoxForGetsAnEmptyReasonWhenThePolicyRequiresOne() {
    policy(STRICT);

    open("Open 'Client.reset()' for this test class with @GlassBoxFor", "client.reset()", "reset");

    assertTrue(
        myFixture.getFile().getText(),
        myFixture
            .getFile()
            .getText()
            .contains("@GlassBoxFor(methods = \"reset\", reason = \"\") Client client"));
  }

  public void testAGlassBoxForAcceptsAFrameworkAnnotationOfTheLibraryClass() {
    policy("{\"frameworkPackages\": [\"com.acme.sdk.Managed\"]}");
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import com.acme.sdk.ManagedClient;
        class CalcTest {
          void use(ManagedClient client) { client.reset(); }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");
    moveCaretTo("reset");

    myFixture.launchAction(
        intention("Open 'ManagedClient.reset()' for this test class with @GlassBoxFor"));

    assertTrue(
        myFixture.getFile().getText(),
        myFixture
            .getFile()
            .getText()
            .contains(
                "@GlassBoxFor(methods = \"reset\", reason = \"\", accept = Conflict.FRAMEWORK)"
                    + " ManagedClient client"));
  }

  public void testAddsTheMissingAttributesWithTheCaretInTheFirstPlaceholder() {
    TemplateManagerImpl.setTemplateTesting(getTestRootDisposable());
    policy(STRICT);
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.addFileToProject(
        "com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox("pricing rules") private int state;
        }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Calc.java");
    moveCaretTo("GlassBox(");

    myFixture.launchAction(intention("Add missing GlassBox attributes"));

    String text = myFixture.getEditor().getDocument().getText();
    assertTrue(text, text.contains("@GlassBox(value = \"pricing rules\", until = \"\")"));
    assertEquals(text.indexOf("until = \"") + "until = \"".length(), caret());
    TemplateState template = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
    assertNotNull(template);
    finish(template);
  }

  public void testTabMovesFromOnePlaceholderToTheNext() {
    TemplateManagerImpl.setTemplateTesting(getTestRootDisposable());
    policy(STRICT);
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.addFileToProject(
        "com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
        }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Calc.java");
    moveCaretTo("GlassBox private");

    myFixture.launchAction(intention("Add missing GlassBox attributes"));

    String text = myFixture.getEditor().getDocument().getText();
    assertTrue(text, text.contains("@GlassBox(value = \"\", until = \"\")"));
    assertEquals(text.indexOf("value = \"") + "value = \"".length(), caret());
    TemplateState template = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
    assertNotNull(template);
    myFixture.performEditorAction(IdeActions.ACTION_EDITOR_NEXT_TEMPLATE_VARIABLE);
    assertEquals(text.indexOf("until = \"") + "until = \"".length(), caret());
    finish(template);
  }

  private void finish(TemplateState template) {
    WriteCommandAction.runWriteCommandAction(getProject(), () -> template.gotoEnd(false));
  }

  public void testAddsTheReasonAnAcceptedConflictNeedsToAGlassBoxFor() {
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.addFileToProject(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.Conflict;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = Client.class, methods = "reset", accept = Conflict.OVERRIDE)
        class ClientTest {}
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/ClientTest.java");
    moveCaretTo("GlassBoxFor(type");

    myFixture.launchAction(intention("Add missing GlassBox attributes"));

    assertTrue(
        myFixture.getFile().getText(),
        myFixture
            .getFile()
            .getText()
            .contains(
                "@GlassBoxFor(type = Client.class, methods = \"reset\", accept = Conflict.OVERRIDE,"
                    + " reason = \"\")"));
  }

  public void testNothingToAddWhenEveryRequiredAttributeIsThere() {
    policy(STRICT);
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.addFileToProject(
        "com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox(value = "", until = "") private int state;
        }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Calc.java");
    moveCaretTo("GlassBox(");

    assertFalse(hasIntention("Add missing GlassBox attributes"));
  }

  /** Applies an access fix in a fresh test class that uses {@code use} on {@code calc}. */
  private void open(String fix, String use, String marker) {
    String path = "test/com/acme/CalcTest.java";
    String source =
        use.startsWith("client")
            ? """
            package com.acme;
            import com.acme.sdk.Client;
            class CalcTest {
              void use(Client client) { %s; }
            }
            """
                .formatted(use)
            : """
            package com.acme;
            class CalcTest {
              Object use(Calc calc) { return %s; }
            }
            """
                .formatted(use);
    // Written anew for every fix: a test may open several members one after the other.
    write(path, source);
    myFixture.configureFromTempProjectFile(path);
    moveCaretTo(marker);
    myFixture.launchAction(intention(fix));
  }

  private void assertContains(String path, String expected) {
    String text = text(path);
    assertTrue(text, text.replaceAll("\\s+", " ").contains(expected));
  }

  private int caret() {
    return myFixture.getEditor().getCaretModel().getOffset();
  }
}
