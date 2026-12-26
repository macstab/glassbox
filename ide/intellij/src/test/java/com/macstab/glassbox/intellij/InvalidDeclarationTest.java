/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.daemon.GutterMark;

/** A declaration the build does not open under the project's policy opens nothing in the IDE. */
public class InvalidDeclarationTest extends GlassBoxTestCase {

  private static final String CALC_TEST =
      """
      package com.acme.other;
      class CalcTest { int use(com.acme.Calc calc) { return calc.state; } }
      """;

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  public void testATargetDeniedByThePolicyIsNotOpened() {
    policy("{\"denyTargets\": [\"com.acme.Calc\"]}");
    calc("public class Calc { @GlassBox(\"why\") private int state; }");
    assertEquals(List.of("state"), accessErrors("test/com/acme/other/CalcTest.java", CALC_TEST));
  }

  public void testAnExpiredDeclarationIsNotOpenedWhenThePolicyClosesIt() {
    policy("{\"closeExpired\": true, \"projectVersion\": \"2.0.0\"}");
    calc("public class Calc { @GlassBox(value = \"why\", until = \"1.0\") private int state; }");
    assertEquals(List.of("state"), accessErrors("test/com/acme/other/CalcTest.java", CALC_TEST));
  }

  public void testAnExpiredDeclarationStaysOpenWhileThePolicyKeepsIt() {
    policy("{\"projectVersion\": \"2.0.0\"}");
    calc("public class Calc { @GlassBox(value = \"why\", until = \"1.0\") private int state; }");
    assertEquals(List.of(), accessErrors("test/com/acme/other/CalcTest.java", CALC_TEST));
  }

  public void testATypeLevelSelectionOfADeniedTypeOpensNoMember() {
    policy("{\"denyTargets\": [\"com.acme.Calc\"]}");
    calc("@GlassBox(value = \"why\", fields = true) public class Calc { private int state; }");
    assertEquals(List.of("state"), accessErrors("test/com/acme/other/CalcTest.java", CALC_TEST));
  }

  public void testATypeLevelSelectionLeavesAMemberThePolicyDeniesClosed() {
    policy("{\"denyMemberNames\": [\"secret\"]}");
    calc(
        """
        @GlassBox(value = "why", all = true)
        public class Calc { private int state; private int secret; }
        """);
    assertEquals(
        List.of("secret"),
        accessErrors(
            "test/com/acme/other/CalcTest.java",
            """
            package com.acme.other;
            class CalcTest { int use(com.acme.Calc calc) { return calc.state + calc.secret; } }
            """));
  }

  public void testATypeLevelSelectionLeavesANestedTypeThePolicyDeniesClosed() {
    policy("{\"denyTargets\": [\"com.acme.Calc.Hidden\"]}");
    calc(
        """
        @GlassBox(value = "why", all = true)
        public class Calc { private int state; private static class Hidden {} }
        """);
    assertEquals(
        List.of("Hidden"),
        accessErrors(
            "test/com/acme/other/CalcTest.java",
            """
            package com.acme.other;
            class CalcTest {
              com.acme.Calc.Hidden hidden;
              int use(com.acme.Calc calc) { return calc.state; }
            }
            """));
  }

  public void testAGlassBoxForOfADeniedTypeOpensNothing() {
    policy("{\"denyTargets\": [\"com.acme.sdk.Client\"]}");
    assertEquals(
        List.of("retries"),
        clientTest("@GlassBoxFor(fields = \"retries\") Client client;", "return client.retries"));
  }

  public void testAGlassBoxForLeavesANestedTypeThePolicyDeniesClosed() {
    policy("{\"denyTargets\": [\"com.acme.sdk.Client.Session\"]}");
    assertEquals(
        List.of("Session"),
        clientTest(
            "@GlassBoxFor(types = \"Session\") Client client;",
            "Client.Session session = null; return 0"));
  }

  public void testAGlassBoxForLeavesAMemberThePolicyDeniesClosed() {
    policy("{\"denyMemberNames\": [\"retries\"]}");
    assertEquals(
        List.of("retries"),
        clientTest(
            "@GlassBoxFor(fields = \"retries\", methods = \"reset\") Client client;",
            "client.reset(); return client.retries"));
  }

  public void testAGlassBoxForOfALocalClassOpensNothing() {
    assertEquals(
        List.of("retries"),
        clientTest(
            "",
            """
            class Local extends Client {}
            @GlassBoxFor(fields = "retries", inherited = true) Local local = new Local();
            return local.retries\
            """));
  }

  public void testADeniedTargetGetsNoOpenedGutterIcon() {
    policy("{\"denyTargets\": [\"com.acme.Calc\"]}");
    calc("public class Calc { @GlassBox(\"why\") private int state; }");
    myFixture.configureFromTempProjectFile("com/acme/Calc.java");
    List<String> tooltips =
        myFixture.findAllGutters().stream().map(GutterMark::getTooltipText).toList();
    assertTrue(
        tooltips.toString(), tooltips.stream().noneMatch(t -> t.startsWith("Opened for tests")));
  }

  /** The access errors of a test of the library's Client: a declaration, and a method body. */
  private List<String> clientTest(String declaration, String body) {
    return accessErrors(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          %s
          int use() { %s; }
        }
        """
            .formatted(declaration, body));
  }

  private void calc(String declaration) {
    myFixture.addFileToProject(
        "com/acme/Calc.java",
        "package com.acme;\nimport com.macstab.glassbox.GlassBox;\n" + declaration);
  }
}
