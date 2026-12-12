/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.psi.PsiElement;
import com.macstab.glassbox.rules.Policy;

/**
 * {@link OpenedMembers#policy} caches a content root's virtual-only lookup. The cache must not be
 * invalidated by a save that has nothing to do with the {@code policy.json} files the lookup
 * visits, but must still see a change to one of them.
 */
public class VirtualPolicyCacheTest extends GlassBoxTestCase {

  public void testAnUnrelatedSaveDoesNotInvalidateTheCachedPolicy() {
    policy("{\"access\": {\"denyTestClasses\": [\".*Test\"]}}");
    PsiElement place = place();

    Policy first = OpenedMembers.policy(place);
    myFixture.addFileToProject("com/acme/Unrelated.java", "package com.acme; class Unrelated {}");
    Policy second = OpenedMembers.policy(place);

    assertSame(first, second);
  }

  public void testAPolicyChangeInvalidatesTheCache() {
    policy("{\"access\": {\"denyTestClasses\": [\".*Test\"]}}");
    PsiElement place = place();

    Policy first = OpenedMembers.policy(place);
    policy("{\"access\": {\"denyTestClasses\": [\".*OtherTest\"]}}");
    Policy second = OpenedMembers.policy(place);

    assertFalse(first.equals(second));
  }

  public void testTheCacheBelongsToTheProjectNotToTheClass() {
    policy("{\"access\": {\"denyTestClasses\": [\".*Test\"]}}");

    OpenedMembers.policy(place());

    assertFalse(OpenedMembers.virtualPolicies(getProject()).isEmpty());
    assertSame(
        OpenedMembers.virtualPolicies(getProject()), OpenedMembers.virtualPolicies(getProject()));
  }

  private PsiElement place() {
    myFixture.addFileToProject("com/acme/Calc.java", "package com.acme; public class Calc {}");
    myFixture.configureFromTempProjectFile("com/acme/Calc.java");
    return myFixture.getFile();
  }
}
