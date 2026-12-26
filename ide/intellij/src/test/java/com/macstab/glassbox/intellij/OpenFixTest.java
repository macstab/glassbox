/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

/** The quick fixes on access errors in test code, against the real Java highlighting. */
public class OpenFixTest extends GlassBoxTestCase {

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package com.acme;
        public class Calc {
          private int state;
          private void step() {}
          private static class Rate {}
        }
        """);
  }

  public void testOpensAMemberOfTheMainCodeWithGlassBox() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          int use(Calc calc) { return calc.state; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");
    moveCaretTo("state;");

    myFixture.launchAction(intention("Open 'Calc.state' for tests with @GlassBox"));

    assertTrue(
        text("com/acme/Calc.java"),
        text("com/acme/Calc.java").contains("@GlassBox(\"\")\n  private int state;"));
    assertTrue(text("com/acme/Calc.java").contains("import com.macstab.glassbox.GlassBox;"));
    assertEquals(List.of(), accessErrors());
  }

  public void testAFixWhoseMemberWasOpenedMeanwhileChangesNothing() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          int use(Calc calc) { return calc.state; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");
    moveCaretTo("state;");
    var fix = intention("Open 'Calc.state' for tests with @GlassBox");
    var state = myFixture.findClass("com.acme.Calc").findFieldByName("state", false);
    com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(
        getProject(),
        () -> {
          state.getModifierList().addAnnotation("com.macstab.glassbox.GlassBox");
        });
    String calc = text("com/acme/Calc.java");
    String test = myFixture.getFile().getText();

    myFixture.launchAction(fix);

    assertEquals(calc, text("com/acme/Calc.java"));
    assertEquals(test, myFixture.getFile().getText());
  }

  public void testTheNarrowerFixOpensOnlyForThisTestClass() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          int use(Calc calc) { return calc.state; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");
    moveCaretTo("state;");

    myFixture.launchAction(intention("Open 'Calc.state' only for CalcTest with @GlassBox"));

    assertTrue(
        text("com/acme/Calc.java"),
        text("com/acme/Calc.java").contains("@GlassBox(value = \"\", testClasses = \"CalcTest\")"));
    assertEquals(List.of(), accessErrors());
  }

  public void testOpensALibraryMemberOnTheFieldItIsReachedThrough() {
    myFixture.addFileToProject(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        class ClientTest {
          Client client = new Client();
          void use() { client.reset(); }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/ClientTest.java");
    moveCaretTo("reset");

    myFixture.launchAction(
        intention("Open 'Client.reset()' for this test class with @GlassBoxFor"));

    assertTrue(
        myFixture.getFile().getText(),
        myFixture
            .getFile()
            .getText()
            .contains("@GlassBoxFor(methods = \"reset\", reason = \"\")\n  Client client"));
    assertEquals(List.of(), accessErrors());
  }

  public void testExtendsAnExistingDeclaration() {
    myFixture.addFileToProject(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(methods = "reset", reason = "retries") Client client = new Client();
          void use() { client.reset(); int r = client.retries; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/ClientTest.java");
    moveCaretTo("retries;");

    myFixture.launchAction(
        intention("Open 'Client.retries' for this test class with @GlassBoxFor"));

    assertTrue(
        myFixture.getFile().getText(),
        myFixture
            .getFile()
            .getText()
            .contains(
                "@GlassBoxFor(methods = \"reset\", fields = \"retries\", reason = \"retries\")"));
    assertEquals(List.of(), accessErrors());
  }

  public void testDeclaresOnTheTestClassForConstructorsAndNestedTypes() {
    myFixture.addFileToProject(
        "test/com/acme/SessionTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        class SessionTest {
          Object create() { return new Client("x"); }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/SessionTest.java");
    moveCaretTo("Client(\"x\")");

    myFixture.launchAction(
        intention("Open 'Client.Client()' for this test class with @GlassBoxFor"));

    assertTrue(
        myFixture.getFile().getText(),
        myFixture
            .getFile()
            .getText()
            .contains(
                "@GlassBoxFor(type = Client.class, constructors = \"\\\\(java\\\\.lang\\\\.String\\\\)\", reason = \"\")"));
    assertEquals(List.of(), accessErrors());
  }

  public void testAVarargsConstructorPatternNamesAnArray() {
    myFixture.addFileToProject(
        "test/com/acme/OuterTest.java",
        """
        package com.acme;
        import com.acme.sdk.Outer;
        class OuterTest {
          Object create() { return new Outer("a", "b"); }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/OuterTest.java");
    moveCaretTo("Outer(\"a\"");

    myFixture.launchAction(intention("Open 'Outer.Outer()' for this test class with @GlassBoxFor"));

    assertTrue(
        myFixture.getFile().getText(),
        myFixture
            .getFile()
            .getText()
            .contains(
                "@GlassBoxFor(type = Outer.class, constructors = \"\\\\(java\\\\.lang\\\\.String\\\\[\\\\]\\\\)\", reason = \"\")"));
    assertEquals(List.of(), accessErrors());
  }

  public void testAnInnerClassConstructorPatternLeavesOutTheEnclosingInstance() {
    myFixture.addFileToProject(
        "test/com/acme/InnerTest.java",
        """
        package com.acme;
        import com.acme.sdk.Outer;
        class InnerTest {
          Object create(Outer outer) { return outer.new Inner("a"); }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/InnerTest.java");
    moveCaretTo("Inner(\"a\")");

    myFixture.launchAction(intention("Open 'Inner.Inner()' for this test class with @GlassBoxFor"));

    assertTrue(
        myFixture.getFile().getText(),
        myFixture
            .getFile()
            .getText()
            .contains("constructors = \"\\\\(java\\\\.lang\\\\.String\\\\)\""));
    assertEquals(List.of(), accessErrors());
  }

  public void testMainCodeGetsNoFix() {
    myFixture.addFileToProject(
        "com/acme/Main.java",
        """
        package com.acme;
        class Main { int use(Calc calc) { return calc.state; } }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Main.java");
    moveCaretTo("state;");

    assertFalse(hasIntention("Open 'Calc.state'"));
  }

  public void testJdkClassesGetNoFix() {
    myFixture.addFileToProject(
        "test/com/acme/JdkTest.java",
        """
        package com.acme;
        class JdkTest { Object use(String s) { return s.value; } }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/JdkTest.java");
    moveCaretTo("value");

    assertFalse(hasIntention("Open "));
  }

  public void testATestHelperOfTheTestSourcesGetsNoFix() {
    myFixture.addFileToProject(
        "test/com/acme/Helper.java", "package com.acme; class Helper { private int secret; }");
    myFixture.addFileToProject(
        "test/com/acme/HelperTest.java",
        """
        package com.acme;
        class HelperTest { int use(Helper helper) { return helper.secret; } }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/HelperTest.java");
    moveCaretTo("secret;");

    assertFalse(hasIntention("Open "));
  }

  public void testOpensAPrivateNestedClassWithGlassBox() {
    myFixture.addFileToProject(
        "test/com/acme/RateTest.java",
        """
        package com.acme;
        class RateTest { Calc.Rate rate; }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/RateTest.java");
    moveCaretTo("Rate rate");

    myFixture.launchAction(intention("Open 'Rate' for tests with @GlassBox"));

    assertTrue(
        text("com/acme/Calc.java"),
        text("com/acme/Calc.java").contains("@GlassBox(\"\")\n  private static class Rate"));
  }

  public void testTheFrameworkConflictJoinsTheConflictsAnExistingDeclarationAccepts() {
    policy("{\"frameworkPackages\": [\"com.acme.sdk.Managed\"]}");
    String[][] cases = {
      {"Conflict.OVERRIDE", "{Conflict.OVERRIDE, Conflict.FRAMEWORK}"},
      {"{Conflict.OVERRIDE}", "{Conflict.OVERRIDE, Conflict.FRAMEWORK}"},
      {"Conflict.FRAMEWORK", "Conflict.FRAMEWORK"}
    };
    for (int i = 0; i < cases.length; i++) {
      String path = "test/com/acme/Managed" + i + "Test.java";
      myFixture.addFileToProject(
          path,
          """
          package com.acme;
          import com.acme.sdk.ManagedClient;
          import com.macstab.glassbox.api.Conflict;
          import com.macstab.glassbox.api.GlassBoxFor;
          class Managed%dTest {
            @GlassBoxFor(fields = "x", reason = "r", accept = %s) ManagedClient client;
            void use() { client.reset(); }
          }
          """
              .formatted(i, cases[i][0]));
      myFixture.configureFromTempProjectFile(path);
      moveCaretTo("reset");

      myFixture.launchAction(
          intention("Open 'ManagedClient.reset()' for this test class with @GlassBoxFor"));

      String text = myFixture.getFile().getText().replaceAll("\\s+", " ");
      assertTrue(
          text,
          text.contains(
              "@GlassBoxFor(methods = \"reset\", fields = \"x\", reason = \"r\", accept = "
                  + cases[i][1]
                  + ") ManagedClient client;"));
    }
  }

  public void testAnImportOfAPrivateLibraryTypeGetsNoFixBecauseThereIsNoTestClassToAnnotate() {
    myFixture.addFileToProject(
        "test/com/acme/SessionTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client.Session;
        class SessionTest {}
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/SessionTest.java");
    moveCaretTo("Session;");

    assertEquals(List.of("Session"), accessErrors());
    assertFalse(hasIntention("Open "));
  }

  public void testADeclarationThatSelectsNoMembersGetsNoFixBecauseItOpensThemAlready() {
    myFixture.addFileToProject(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.Access;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(reason = "reads only", allow = Access.READ) Client client;
          void use() { client.retries = 1; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/ClientTest.java");
    moveCaretTo("retries = 1");

    assertEquals(List.of("retries"), accessErrors());
    assertFalse(hasIntention("Open "));
  }

  public void testANestedTypeIsStillOfferedOnADeclarationWithoutSelection() {
    myFixture.addFileToProject(
        "test/com/acme/SessionTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = Client.class, reason = "opened")
        class SessionTest {
          Object create() { return new Client.Session(); }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/SessionTest.java");
    moveCaretTo("Session()");

    assertTrue(myFixture.getAvailableIntentions().toString(), hasIntention("Open "));
  }

  private void typeLevel(String annotation) {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        %s
        public class Typed {
          private int state;
          private void step() {}
        }
        """
            .formatted(annotation));
    myFixture.addFileToProject(
        "test/com/acme/TypedTest.java",
        """
        package com.acme;
        class TypedTest {
          void use(Typed typed) { typed.step(); }
          int read(Typed typed) { return typed.state; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/TypedTest.java");
  }

  public void testAMemberThatTheClassLevelGlassBoxSelectsGetsNoSecondGlassBox() {
    typeLevel("@GlassBox(value = \"why\", methods = true, testClasses = \"Other\")");
    moveCaretTo("step()");

    assertFalse(myFixture.getAvailableIntentions().toString(), hasIntention("Open "));
  }

  public void testAMemberThatTheClassLevelGlassBoxDoesNotSelectStillGetsTheFix() {
    typeLevel("@GlassBox(value = \"why\", fields = true, testClasses = \"Other\")");
    moveCaretTo("step()");

    assertTrue(myFixture.getAvailableIntentions().toString(), hasIntention("Open "));
  }

  public void testAllSelectsEveryKindOfMember() {
    typeLevel("@GlassBox(value = \"why\", all = true, testClasses = \"Other\")");
    moveCaretTo("state;");

    assertFalse(myFixture.getAvailableIntentions().toString(), hasIntention("Open "));
  }

  public void testTheOpeningDoesNotWriteAGlassBoxOnAMemberTheClassOpensAlready() {
    typeLevel("@GlassBox(value = \"why\", methods = true)");
    var step = myFixture.findClass("com.acme.Typed").findMethodsByName("step", false)[0];

    String before = text("com/acme/Typed.java");

    assertNull(Openers.openWithGlassBox(step, step, null, false));
    assertEquals(before, text("com/acme/Typed.java"));
  }
}
