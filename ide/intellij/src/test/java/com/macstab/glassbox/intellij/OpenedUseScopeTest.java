/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.openapi.project.IndexNotReadyException;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiMember;
import com.intellij.testFramework.DumbModeTestUtils;
import com.intellij.testFramework.PsiTestUtil;

/**
 * Find Usages, rename and the gutter icon reach the tests that use a member the build opens for
 * them, by {@code @GlassBox} or by a {@code @GlassBoxFor} in the test, wherever the build's test
 * code is.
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

  public void testAMemberThatAGlassBoxForInTestCodeOpensIsUsedByTheTests() {
    myFixture.addFileToProject(
        "test/com/acme/other/SecretTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = com.acme.Calc.class, methods = "secret", reason = "why")
        class SecretTest {
          int use(com.acme.Calc calc) { return calc.secret(); }
        }
        """);

    assertEquals(List.of("SecretTest.java"), usagesOf("secret"));
  }

  public void testAGlassBoxForInAListAndOnAFieldOpensTheMembersAsWell() {
    myFixture.addFileToProject(
        "test/com/acme/other/ListTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor.List({@GlassBoxFor(type = com.acme.Calc.class, methods = "secret", reason = "why")})
        class ListTest {
          int use(com.acme.Calc calc) { return calc.secret(); }
        }
        """);
    myFixture.addFileToProject(
        "test/com/acme/other/FieldTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        class FieldTest {
          @GlassBoxFor(fields = "hidden", reason = "why") com.acme.Calc calc;
          int use() { return calc.hidden; }
        }
        """);

    assertEquals(List.of("ListTest.java"), usagesOf("secret"));
    assertEquals(List.of("FieldTest.java"), usagesOf("hidden"));
  }

  public void testAMemberThatNoGlassBoxForNamesKeepsIntelliJsUseScope() {
    myFixture.addFileToProject(
        "test/com/acme/other/OtherTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = com.acme.Calc.class, methods = "other", reason = "why")
        class OtherTest {
          int use(com.acme.Calc calc) { return calc.hidden; }
        }
        """);
    myFixture.addFileToProject(
        "test/com/acme/other/BrokenTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = com.acme.Missing.class, methods = "secret", reason = "why")
        class BrokenTest {}
        """);

    myFixture.addFileToProject(
        "test/com/acme/other/package-info.java",
        """
        @com.macstab.glassbox.api.GlassBoxFor(type = com.acme.Calc.class, methods = "secret")
        package com.acme.other;
        """);

    assertEquals(List.of(), usagesOf("secret"));
    assertEquals(List.of(), usagesOf("hidden"));
  }

  public void testAGlassBoxForInMainCodeOpensNothing() {
    myFixture.addFileToProject(
        "com/acme/other/MainDeclaration.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = com.acme.Calc.class, methods = "secret", reason = "why")
        class MainDeclaration {}
        """);

    assertEquals(List.of(), usagesOf("secret"));
  }

  public void testNoMemberIsWidenedWhileTheIndicesAreBuilding() {
    myFixture.addFileToProject(
        "test/com/acme/other/SecretTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = com.acme.Calc.class, methods = "secret", reason = "why")
        class SecretTest {}
        """);
    PsiMember secret = myFixture.findClass("com.acme.Calc").findMethodsByName("secret", false)[0];

    assertNotNull(new OpenedUseScope().getAdditionalUseScope(secret));
    DumbModeTestUtils.runInDumbModeSynchronously(
        getProject(), () -> assertNull(new OpenedUseScope().getAdditionalUseScope(secret)));
  }

  public void testAPublicMemberOfAPublicClassIsNotWidenedForItIsOpenToEveryUse() {
    myFixture.addClass(
        """
        package com.acme;
        public class Open {
          public int shown() { return 1; }
          int shy() { return 1; }
          public static class Nested { public int deep() { return 1; } }
          static class Hidden { public int buried() { return 1; } }
        }
        """);
    myFixture.addFileToProject(
        "test/com/acme/other/OpenTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = com.acme.Open.class, methods = {"shown", "shy"}, reason = "why")
        @GlassBoxFor(type = com.acme.Open.Nested.class, methods = "deep", reason = "why")
        @GlassBoxFor(type = com.acme.Open.Hidden.class, methods = "buried", reason = "why")
        class OpenTest {}
        """);
    PsiClass open = myFixture.findClass("com.acme.Open");

    assertNull(
        new OpenedUseScope().getAdditionalUseScope(open.findMethodsByName("shown", false)[0]));
    assertNotNull(
        new OpenedUseScope().getAdditionalUseScope(open.findMethodsByName("shy", false)[0]));
    assertNull(
        new OpenedUseScope()
            .getAdditionalUseScope(open.findInnerClassByName("Nested", false).getMethods()[0]));
    assertNotNull(
        new OpenedUseScope()
            .getAdditionalUseScope(open.findInnerClassByName("Hidden", false).getMethods()[0]));
  }

  public void testADeclarationAddedLaterWidensTheMemberItNames() {
    PsiMember secret = myFixture.findClass("com.acme.Calc").findMethodsByName("secret", false)[0];
    assertNull(new OpenedUseScope().getAdditionalUseScope(secret));

    myFixture.addFileToProject(
        "test/com/acme/other/LateTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = com.acme.Calc.class, methods = "secret", reason = "why")
        class LateTest {}
        """);

    assertNotNull(new OpenedUseScope().getAdditionalUseScope(secret));
  }

  public void testTheTestScopesOfAProjectAreEqual() {
    assertEquals(OpenedUseScope.testScope(getProject()), OpenedUseScope.testScope(getProject()));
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

  public void testNoMemberIsWidenedWhenTheIndicesStopBeingReadyDuringTheQuery() {
    myFixture.addFileToProject(
        "test/com/acme/other/SecretTest.java",
        """
        package com.acme.other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = com.acme.Calc.class, methods = "secret", reason = "why")
        class SecretTest {}
        """);
    PsiMember secret = myFixture.findClass("com.acme.Calc").findMethodsByName("secret", false)[0];

    assertTrue(OpenedMembers.openedByGlassBoxFor(secret, OpenedMembers::openingsInProject));
    assertFalse(
        OpenedMembers.openedByGlassBoxFor(
            secret,
            project -> {
              throw IndexNotReadyException.create();
            }));
  }
}
