/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.Set;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.psi.PsiAnonymousClass;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiField;
import com.intellij.psi.PsiImportStatement;
import com.intellij.psi.util.PsiTreeUtil;

/** What the openers write, and where they leave an element alone. */
public class OpenersTest extends GlassBoxTestCase {

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  public void testAnOpenedElementAndOneWithoutModifiersGetNoSecondGlassBox() {
    myFixture.configureByText(
        "Calc.java",
        """
        import com.macstab.glassbox.GlassBox;
        class Calc {
          @GlassBox("why") private int state;
          Object anonymous = new Object() {};
        }
        """);
    PsiField state = myFixture.findClass("Calc").findFieldByName("state", false);
    PsiAnonymousClass anonymous =
        PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiAnonymousClass.class);
    String before = myFixture.getFile().getText();

    assertNull(Openers.openWithGlassBox(state, state, null, false));
    assertNull(Openers.openWithGlassBox(anonymous, anonymous, null, false));
    assertEquals(before, myFixture.getFile().getText());
  }

  public void testWithoutATestClassAtThePlaceTheOpeningIsNotRestricted() {
    myFixture.addClass("package com.acme; public class Calc { private int state; }");
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        "package com.acme;\nimport com.acme.Calc;\nclass CalcTest {}");
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");
    PsiImportStatement imported =
        PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiImportStatement.class);
    PsiField state = myFixture.findClass("com.acme.Calc").findFieldByName("state", false);

    WriteCommandAction.runWriteCommandAction(
        getProject(),
        () -> {
          Openers.openWithGlassBox(state, state, imported, true);
        });

    String calc = text("com/acme/Calc.java");
    assertTrue(calc, calc.contains("@GlassBox(\"\")"));
    assertFalse(calc, calc.contains("testClasses"));
  }

  public void testAFrameworkAnnotationOnTheElementItselfIsAConflict() {
    policy("{\"frameworkPackages\": [\"com.acme.Managed\"]}");
    myFixture.addClass("package com.acme; public @interface Managed {}");
    myFixture.configureByText("Calc.java", "class Calc { @com.acme.Managed private int managed; }");
    PsiField managed = myFixture.findClass("Calc").findFieldByName("managed", false);

    assertEquals(
        Set.of(com.macstab.glassbox.rules.ConflictKind.FRAMEWORK),
        Openers.conflicts(managed, OpenedMembers.policy(managed)));
  }

  public void testElementsWithoutAFrameworkAnnotationHaveNoConflict() {
    policy("{\"frameworkPackages\": [\"com.acme.Managed\"]}");
    myFixture.configureByText(
        "Calc.java",
        """
        class Calc {
          @Deprecated private int old;
          @ private int broken;
          Object anonymous = new Object() { private int inside; };
        }
        """);
    PsiClass calc = myFixture.findClass("Calc");
    PsiField inside =
        PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiAnonymousClass.class)
            .findFieldByName("inside", false);
    var policy = OpenedMembers.policy(calc);

    assertTrue(policy.isFrameworkAnnotation("com.acme.Managed"));
    assertEquals(Set.of(), Openers.conflicts(calc.findFieldByName("old", false), policy));
    assertEquals(Set.of(), Openers.conflicts(calc.findFieldByName("broken", false), policy));
    assertEquals(Set.of(), Openers.conflicts(inside, policy));
  }

  public void testGlassBoxForNeedsATestClassAtThePlace() {
    myFixture.addFileToProject(
        "test/com/acme/ClientTest.java",
        "package com.acme;\nimport com.acme.sdk.Client;\nclass ClientTest {}");
    myFixture.configureFromTempProjectFile("test/com/acme/ClientTest.java");
    PsiImportStatement imported =
        PsiTreeUtil.findChildOfType(myFixture.getFile(), PsiImportStatement.class);
    PsiClass client = myFixture.findClass("com.acme.sdk.Client");
    String before = myFixture.getFile().getText();

    WriteCommandAction.runWriteCommandAction(
        getProject(),
        () -> assertNull(Openers.openWithGlassBoxFor(client.getMethods()[0], imported)));

    assertEquals(before, myFixture.getFile().getText());
  }

  public void testADeclarationThatSelectsNoMembersIsLeftAsItIs() {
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
    PsiField retries = myFixture.findClass("com.acme.sdk.Client").findFieldByName("retries", false);
    var place =
        myFixture.getFile().findElementAt(myFixture.getFile().getText().indexOf("retries = 1"));
    String before = myFixture.getFile().getText();

    WriteCommandAction.runWriteCommandAction(
        getProject(), () -> assertNull(Openers.openWithGlassBoxFor(retries, place)));

    assertEquals(before, myFixture.getFile().getText());
  }
}
