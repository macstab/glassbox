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
        text("com/acme/Calc.java").contains("@GlassBox(\"used directly by CalcTest\")"));
    assertTrue(text("com/acme/Calc.java").contains("import com.macstab.glassbox.GlassBox;"));
    assertEquals(List.of(), accessErrors());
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
        text("com/acme/Calc.java")
            .contains(
                "@GlassBox(value = \"used directly by CalcTest\", testClasses = \"CalcTest\")"));
    assertEquals(List.of(), accessErrors());
  }

  public void testSecretsAreRatedAHighRisk() {
    myFixture.addClass(
        """
        package com.acme;
        public class Vault {
          private char[] pin;
          private String apiToken;
          private int count;
        }
        """);
    var vault = myFixture.findClass("com.acme.Vault");
    assertEquals(
        "com.macstab.glassbox.api.Risk.HIGH", Openers.riskFor(vault.findFieldByName("pin", false)));
    assertEquals(
        "com.macstab.glassbox.api.Risk.HIGH",
        Openers.riskFor(vault.findFieldByName("apiToken", false)));
    assertNull(Openers.riskFor(vault.findFieldByName("count", false)));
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
            .contains(
                "@GlassBoxFor(methods = \"reset\", reason = \"used directly by ClientTest\")\n  Client client"));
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
                "@GlassBoxFor(type = Client.class, constructors = \"\\\\(java\\\\.lang\\\\.String\\\\)\", reason = \"used directly by SessionTest\")"));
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
}
