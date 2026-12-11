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

  public void testASubclassThatWouldOverrideACalledMethodIsAccepted() {
    myFixture.addClass(
        """
        package com.acme;
        public class Calc {
          private int twice(int value) { return 2 * value; }
          int quadruple(int value) { return twice(twice(value)); }
        }
        """);
    myFixture.addClass(
        "package com.acme; class FastCalc extends Calc { int twice(int value) { return value; } }");

    open("Open 'Calc.twice()' for tests with @GlassBox", "calc.twice(1)", "twice(1)");

    assertContains(
        "com/acme/Calc.java",
        "@GlassBox(value = \"\", accept = GlassBox.OVERRIDE) private int twice(int value)");
  }

  public void testATestSubclassOverridesEvenWithoutCalls() {
    myFixture.addClass(
        "package com.acme; public class Calc { private int twice(int value) { return value; } }");
    myFixture.addFileToProject(
        "test/com/acme/FakeCalc.java",
        "package com.acme; class FakeCalc extends Calc { int twice(int value) { return 0; } }");

    open("Open 'Calc.twice()' for tests with @GlassBox", "calc.twice(1)", "twice(1)");

    assertContains(
        "com/acme/Calc.java",
        "@GlassBox(value = \"\", accept = GlassBox.OVERRIDE) private int twice(int value)");
  }

  public void testNoConflictWithoutCallsOrForAStaticOrUnrelatedMethod() {
    myFixture.addClass(
        """
        package com.acme;
        public class Calc {
          private int twice(int value) { return value; }
          private static int half(int value) { return value; }
          private int thrice(int value) { return value; }
          int use() { return half(1) + thrice(1); }
        }
        """);
    myFixture.addClass(
        """
        package com.acme;
        class FastCalc extends Calc {
          int twice(int value) { return value; }
          static int half(int value) { return value; }
          int thrice(String value) { return 0; }
        }
        """);

    open("Open 'Calc.twice()' for tests with @GlassBox", "calc.twice(1)", "twice(1)");
    open("Open 'Calc.half()' for tests with @GlassBox", "Calc.half(1)", "half(1)");
    open("Open 'Calc.thrice()' for tests with @GlassBox", "calc.thrice(1)", "thrice(1)");

    assertContains(
        "com/acme/Calc.java", "@GlassBox(\"used directly by CalcTest\") private int twice");
    assertContains(
        "com/acme/Calc.java", "@GlassBox(\"used directly by CalcTest\") private static int half");
    assertContains(
        "com/acme/Calc.java", "@GlassBox(\"used directly by CalcTest\") private int thrice");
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
