/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.psi.PsiClass;
import com.macstab.glassbox.rules.Policy;

/** Code outside every module, such as a library, has no module of its own to decide by. */
public class LibraryCodeTest extends GlassBoxTestCase {

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  public void testALibraryClassUsesNoGlassBoxAndIsOpenToAndFromEveryModule() {
    myFixture.addClass("package com.acme; public class Calc { private int state; }");
    PsiClass client = myFixture.findClass("com.acme.sdk.Client");
    PsiClass calc = myFixture.findClass("com.acme.Calc");

    assertTrue(GlassBoxModules.uses(calc));
    assertFalse(GlassBoxModules.uses(client));
    assertTrue(GlassBoxModules.opensTo(client, calc));
    assertTrue(GlassBoxModules.opensTo(calc, client));
  }

  public void testALibraryClassHasTheDefaultPolicy() {
    policy("{\"projectVersion\": \"9.9.9\"}");
    myFixture.addClass("package com.acme; public class Calc { private int state; }");

    assertEquals(
        "9.9.9", OpenedMembers.policy(myFixture.findClass("com.acme.Calc")).projectVersion());
    assertEquals(
        Policy.defaults(), OpenedMembers.policy(myFixture.findClass("com.acme.sdk.Client")));
  }
}
