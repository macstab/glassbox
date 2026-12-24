/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

/** The access kind of a reference to an opened type, as the javac plugin decides it. */
public class TypeAccessKindTest extends GlassBoxTestCase {

  public void testATypeArgumentInsideANewExpressionIsAReference() {
    hidden("reference", "class Hidden {}");
    assertEquals(
        List.of(),
        errors(
            """
            java.util.List<com.acme.Calc.Hidden> list =
                new java.util.ArrayList<com.acme.Calc.Hidden>();
            """));
  }

  public void testATypeArgumentInsideANewExpressionIsNoCreation() {
    hidden("new", "class Hidden {}");
    assertEquals(
        List.of("Hidden"),
        errors("Object list = new java.util.ArrayList<com.acme.Calc.Hidden>();"));
  }

  public void testTheClassANewExpressionCreatesIsACreation() {
    hidden("new", "class Hidden { public Hidden() {} }");
    assertEquals(List.of(), errors("Object created = new com.acme.Calc.Hidden();"));
  }

  public void testTheClassAnAnonymousClassExtendsIsACreation() {
    hidden("new", "class Hidden { public Hidden() {} }");
    assertEquals(List.of(), errors("Object created = new com.acme.Calc.Hidden() {};"));
  }

  public void testAThrowsClauseIsAReference() {
    hidden("reference", "class Hidden extends Exception {}");
    assertEquals(List.of(), errors("void run() throws com.acme.Calc.Hidden {}"));
  }

  public void testAnExtendsClauseIsAnExtension() {
    hidden("extend", "class Hidden { public Hidden() {} }");
    assertEquals(List.of(), errors("static class Sub extends com.acme.Calc.Hidden {}"));
  }

  public void testAnImplementsClauseIsAnExtension() {
    hidden("extend", "interface Hidden {}");
    assertEquals(List.of(), errors("static class Impl implements com.acme.Calc.Hidden {}"));
  }

  public void testAThrowsClauseIsNoExtension() {
    hidden("extend", "class Hidden extends Exception {}");
    assertEquals(List.of("Hidden"), errors("void run() throws com.acme.Calc.Hidden {}"));
  }

  /** {@code Calc} with a private nested type that is opened for one kind of access. */
  private void hidden(String allowed, String declaration) {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox(value = "why", allow = "%s") private static %s
        }
        """
            .formatted(allowed, declaration));
  }

  private List<String> errors(String member) {
    return accessErrors(
        "test/com/acme/other/CalcTest.java",
        "package com.acme.other;\nclass CalcTest {\n" + member + "\n}\n");
  }
}
