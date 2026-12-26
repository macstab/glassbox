/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.List;

import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.LoggedErrorProcessor;
import com.intellij.testFramework.PsiTestUtil;
import com.macstab.glassbox.rules.Policy;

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

  public void testTheNearerPolicyDecidesEvenWhenItIsInvalid() {
    write("mod/build/glassbox/policy.json", "{\"projectVersion\": \"7.0.0\"}");
    write("mod/src/build/glassbox/policy.json", "{\"severities\": {\"GB0101\": \"LOUD\"}}");
    PsiFile test = myFixture.addFileToProject("mod/src/test/com/acme/CalcTest.java", CALC_TEST);

    assertEquals(Policy.defaults(), OpenedMembers.policy(test));
  }

  public void testEntriesOfTheWrongKindAreSkipped() throws Exception {
    // A directory where the policy or the version file should be, files where work directories
    // should be: none of them is read.
    myFixture.getTempDirFixture().findOrCreateDir("mod/build/glassbox/policy.json");
    myFixture.getTempDirFixture().findOrCreateDir("mod/out/glassbox/project.version");
    write("mod/out/glassbox/policy.json", "{\"projectVersion\": \"4.0.0\"}");
    write("mod/target/glassbox", "not a directory");
    write("mod/weird/glassbox", "not a directory");
    myFixture.getTempDirFixture().findOrCreateDir("mod/src/build/glassbox");
    write("mod/src/target/glassbox", "not a directory");
    PsiFile test = myFixture.addFileToProject("mod/src/test/com/acme/CalcTest.java", CALC_TEST);

    assertEquals("4.0.0", OpenedMembers.policy(test).projectVersion());
  }

  public void testAWarningIsLoggedOncePerVersionOfThePolicy() throws Exception {
    write("mod/warn/glassbox/policy.json", "{\"severities\": {\"GB9999\": \"ERROR\"}}");
    PsiFile test = myFixture.addFileToProject("mod/src/test/com/acme/CalcTest.java", CALC_TEST);
    List<String> warnings = new ArrayList<>();

    LoggedErrorProcessor.executeWith(
        new LoggedErrorProcessor() {
          @Override
          public boolean processWarn(String category, String message, Throwable t) {
            if (message.contains("mod/warn/glassbox/policy.json")) {
              warnings.add(message);
            }
            return false;
          }
        },
        () -> {
          OpenedMembers.policy(test);
          // Read again, unchanged: no second warning.
          OpenedMembers.virtualPolicies(getProject()).clear();
          OpenedMembers.policy(test);
          write("mod/warn/glassbox/policy.json", "{\"severities\": {\"GB9998\": \"ERROR\"}}");
          OpenedMembers.policy(test);
        });

    assertEquals(warnings.toString(), 2, warnings.size());
  }

  public void testTheWalkStopsAtTheFirstDirectoryWithABuildFile() throws Exception {
    for (String build : List.of("build.gradle.kts", "build.gradle", "pom.xml")) {
      String project = "p-" + build.replace('.', '-');
      write(project + "/" + build, "");
      VirtualFile nested = myFixture.getTempDirFixture().findOrCreateDir(project + "/src");

      List<VirtualFile> visited = OpenedMembers.ancestorsWithinProject(nested, getProject());

      assertEquals(build, List.of(nested, nested.getParent()), visited);
    }
  }

  public void testADirectoryWithoutParentsIsItsOwnOnlyCandidate() {
    VirtualFile orphan = new LightVirtualFile("orphan");

    assertEquals(List.of(orphan), OpenedMembers.ancestorsWithinProject(orphan, getProject()));
  }

  private static final String CALC_TEST = "package com.acme; class CalcTest {}";
}
