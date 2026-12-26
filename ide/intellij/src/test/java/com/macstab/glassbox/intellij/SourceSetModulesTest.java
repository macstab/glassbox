/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.module.JavaModuleType;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.TestModuleProperties;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.builders.JavaModuleFixtureBuilder;
import com.intellij.testFramework.fixtures.JavaCodeInsightFixtureTestCase;

/**
 * Gradle imports each source set as its own module: the test module depends on the main module, but
 * not on its compileOnly libraries, so GlassBox's annotation does not resolve in the tests. The
 * module of the code under test decides.
 */
public class SourceSetModulesTest extends JavaCodeInsightFixtureTestCase {

  private Module test;

  @Override
  protected void tuneFixture(JavaModuleFixtureBuilder<?> moduleBuilder) {
    // No content in the fixture's own module: the three modules below are the project.
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    Module annotations =
        module(
            "annotations",
            false,
            "com/macstab/glassbox/GlassBox.java",
            "package com.macstab.glassbox; public @interface GlassBox { String value() default \"\"; }");
    Module main =
        module(
            "shop.main",
            false,
            "com/acme/Calc.java",
            "package com.acme; public class Calc { private int state; }");
    test =
        module(
            "shop.test",
            true,
            "com/acme/CalcTest.java",
            "package com.acme; class CalcTest { int use(Calc calc) { return calc.state; } }");
    // compileOnly in main: not exported, so the test module does not see it.
    ModuleRootModificationUtil.addDependency(main, annotations);
    ModuleRootModificationUtil.addDependency(test, main);
  }

  public void testTheTestsOfAModuleThatUsesGlassBoxGetItsFixes() {
    // As the Gradle import records it.
    WriteAction.runAndWait(
        () -> TestModuleProperties.getInstance(test).setProductionModuleName("shop.main"));

    assertTrue(GlassBoxModules.uses(file("shop.test/com/acme/CalcTest.java")));
    myFixture.configureFromExistingVirtualFile(
        file("shop.test/com/acme/CalcTest.java").getVirtualFile());
    myFixture
        .getEditor()
        .getCaretModel()
        .moveToOffset(myFixture.getEditor().getDocument().getText().indexOf("state") + 1);
    List<String> fixes =
        myFixture.getAvailableIntentions().stream().map(IntentionAction::getText).toList();
    assertTrue(fixes.toString(), fixes.contains("Open 'Calc.state' for tests with @GlassBox"));
  }

  public void testATestModuleWithoutAProductionModuleDecidesAlone() {
    assertFalse(GlassBoxModules.uses(file("shop.test/com/acme/CalcTest.java")));
  }

  public void testAProductionModuleWithoutGlassBoxDoesNotCount() throws IOException {
    module("shop.other", false, "com/other/Other.java", "package com.other; public class Other {}");
    WriteAction.runAndWait(
        () -> TestModuleProperties.getInstance(test).setProductionModuleName("shop.other"));

    assertFalse(GlassBoxModules.uses(file("shop.test/com/acme/CalcTest.java")));
  }

  public void testThePolicyTheBuildWroteOnDiskTakesEffect() throws IOException {
    Path policy = Path.of(myFixture.getTempDirPath(), "shop.main/build/glassbox/policy.json");
    Files.createDirectories(policy.getParent());
    Files.writeString(policy, "{\"projectVersion\": \"3.1.0\"}");

    assertEquals(
        "3.1.0", OpenedMembers.policy(file("shop.main/com/acme/Calc.java")).projectVersion());
  }

  private Module module(String name, boolean tests, String path, String source) throws IOException {
    Path root = Path.of(myFixture.getTempDirPath(), name);
    Files.createDirectories(root.resolve(path).getParent());
    Files.writeString(root.resolve(path), source);
    VirtualFile dir = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root);
    Module module = PsiTestUtil.addModule(getProject(), JavaModuleType.getModuleType(), name, dir);
    PsiTestUtil.removeAllRoots(module, null);
    PsiTestUtil.addContentRoot(module, dir);
    PsiTestUtil.addSourceRoot(module, dir, tests);
    return module;
  }

  private PsiFile file(String path) {
    VirtualFile file =
        LocalFileSystem.getInstance()
            .refreshAndFindFileByNioFile(Path.of(myFixture.getTempDirPath(), path));
    return PsiManager.getInstance(getProject()).findFile(file);
  }
}
