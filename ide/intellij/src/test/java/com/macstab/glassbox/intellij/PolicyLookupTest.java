/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;

/**
 * Gradle's one-module-per-source-set import gives the test module a content root nested below the
 * project directory the build writes {@code build/glassbox/policy.json} to, as {@code src/test} is
 * below the project root. {@link OpenedMembers#policy} must walk up from the content root to find
 * it there, the way {@code PolicyFiles.near} walks up from a source file for the javac plugin.
 */
public class PolicyLookupTest extends GlassBoxTestCase {

  private VirtualFile nestedRoot;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    nestedRoot = myFixture.getTempDirFixture().findOrCreateDir("mod/src/test");
    PsiTestUtil.addSourceContentToRoots(getModule(), nestedRoot, true);
  }

  @Override
  protected void tearDown() throws Exception {
    try {
      PsiTestUtil.removeContentEntry(getModule(), nestedRoot);
    } catch (Throwable e) {
      addSuppressedException(e);
    } finally {
      super.tearDown();
    }
  }

  public void testAPolicyTwoLevelsAboveTheNestedContentRootStillTakesEffect() {
    write("mod/build/glassbox/policy.json", "{\"access\": {\"denyTestClasses\": [\".*Test\"]}}");
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
        }
        """);
    myFixture.addFileToProject(
        "mod/src/test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          int use(Calc calc) { return calc.state; }
        }
        """);
    myFixture.configureFromTempProjectFile("mod/src/test/com/acme/CalcTest.java");

    assertEquals(java.util.List.of("state"), accessErrors());
  }

  public void testAPolicyOfAnotherVersionKeepsItsKnownSettingsAndIgnoresTheUnknownOnes() {
    write(
        "mod/build/glassbox/policy.json",
        "{\"access\": {\"denyTestClasses\": [\".*Test\"]},"
            + " \"severities\": {\"GB9999\": \"ERROR\"}, \"requiredAudit\": [\"team\"]}");
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
        }
        """);
    myFixture.addFileToProject(
        "mod/src/test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          int use(Calc calc) { return calc.state; }
        }
        """);
    myFixture.configureFromTempProjectFile("mod/src/test/com/acme/CalcTest.java");

    assertEquals(java.util.List.of("state"), accessErrors());
  }

  public void testTheVirtualFallbackNeverWalksAboveTheProjectBase() {
    VirtualFile base = com.intellij.openapi.project.ProjectUtil.guessProjectDir(getProject());

    java.util.List<VirtualFile> visited =
        OpenedMembers.ancestorsWithinProject(nestedRoot, getProject());

    assertEquals(base, visited.get(visited.size() - 1));
    assertFalse("must never walk above the project base", visited.contains(base.getParent()));
  }

  public void testAPolicyUnderACustomBuildDirectoryStillTakesEffect() {
    write("mod/out/glassbox/policy.json", "{\"access\": {\"denyTestClasses\": [\".*Test\"]}}");
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
        }
        """);
    myFixture.addFileToProject(
        "mod/src/test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          int use(Calc calc) { return calc.state; }
        }
        """);
    myFixture.configureFromTempProjectFile("mod/src/test/com/acme/CalcTest.java");

    assertEquals(java.util.List.of("state"), accessErrors());
  }
}
