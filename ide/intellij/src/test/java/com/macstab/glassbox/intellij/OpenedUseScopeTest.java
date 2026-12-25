/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiMember;
import com.intellij.testFramework.PsiTestUtil;

/**
 * Find Usages, rename and the gutter icon reach the tests that use a member {@code @GlassBox}
 * opens, wherever the build's test code is.
 */
public class OpenedUseScopeTest extends GlassBoxTestCase {

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox("why") private int state;
          private int secret() { return 1; }
          private int hidden;
        }
        """);
  }

  private List<String> usagesOf(String member) {
    PsiClass calc = myFixture.findClass("com.acme.Calc");
    PsiMember target =
        calc.findFieldByName(member, false) != null
            ? calc.findFieldByName(member, false)
            : calc.findMethodsByName(member, false)[0];
    return myFixture.findUsages(target).stream()
        .map(usage -> usage.getVirtualFile().getName())
        .toList();
  }

  public void testTheTestSourcesOfThePolicyAreSearchedThoughTheIdeKnowsThemAsMainCode()
      throws Exception {
    policy("{\"testSourceRoots\": [\"test\", \"it\"]}");
    VirtualFile it = myFixture.getTempDirFixture().findOrCreateDir("it");
    PsiTestUtil.addSourceRoot(getModule(), it, false);
    try {
      myFixture.addFileToProject(
          "it/com/acme/other/StateIT.java",
          """
          package com.acme.other;
          class StateIT {
            int read(com.acme.Calc calc) { return calc.state; }
          }
          """);

      assertEquals(List.of("StateIT.java"), usagesOf("state"));
    } finally {
      PsiTestUtil.removeSourceRoot(getModule(), it);
    }
  }

  public void testTheGutterIconListsTheTestsOfThePolicyToo() throws Exception {
    policy("{\"testSourceRoots\": [\"test\", \"it\"]}");
    VirtualFile it = myFixture.getTempDirFixture().findOrCreateDir("it");
    PsiTestUtil.addSourceRoot(getModule(), it, false);
    try {
      myFixture.addFileToProject(
          "it/com/acme/other/StateIT.java",
          """
          package com.acme.other;
          class StateIT {
            int read(com.acme.Calc calc) { return calc.state; }
          }
          """);
      myFixture.configureFromTempProjectFile("com/acme/Calc.java");

      var marker =
          (com.intellij.codeInsight.daemon.LineMarkerInfo.LineMarkerGutterIconRenderer<?>)
              myFixture.findAllGutters().stream()
                  .filter(gutter -> String.valueOf(gutter.getTooltipText()).contains("@GlassBox"))
                  .findFirst()
                  .orElseThrow();
      var targets =
          ((com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo<?>)
                  marker.getLineMarkerInfo())
              .createGotoRelatedItems();

      assertEquals(1, targets.size());
      assertEquals(
          "StateIT.java", targets.iterator().next().getElement().getContainingFile().getName());
    } finally {
      PsiTestUtil.removeSourceRoot(getModule(), it);
    }
  }
}
