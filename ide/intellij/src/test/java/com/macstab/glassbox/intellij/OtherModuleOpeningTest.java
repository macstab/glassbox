/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.externalSystem.ExternalSystemModulePropertyManager;
import com.intellij.openapi.module.JavaModuleType;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.roots.TestModuleProperties;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.builders.JavaModuleFixtureBuilder;
import com.intellij.testFramework.fixtures.JavaCodeInsightFixtureTestCase;

/**
 * The build tests each module against the original classes of the others, so a member that
 * {@code @GlassBox} opens in another module stays closed to a test: only the test's own module, its
 * production module and, for a custom suite of the same Gradle project, the main source set count.
 */
public class OtherModuleOpeningTest extends JavaCodeInsightFixtureTestCase {

  private static final String CALC_TEST =
      "package com.acme; class CalcTest { int use(Calc calc) { return calc.state; } }";

  private Module annotations;
  private Module core;

  @Override
  protected void tuneFixture(JavaModuleFixtureBuilder<?> moduleBuilder) {
    // No content in the fixture's own module: the modules below are the project.
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    annotations = module("annotations");
    source(
        annotations,
        "src",
        false,
        "com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox; public @interface GlassBox { String value() default \"\"; }");
    core = module("core");
    source(
        core,
        "src",
        false,
        "com/acme/Calc.java",
        "package com.acme; import com.macstab.glassbox.GlassBox;"
            + " public class Calc { @GlassBox(\"r\") private int state; }");
    ModuleRootModificationUtil.addDependency(core, annotations);
  }

  public void testATestOfAnotherModuleKeepsTheErrorAndGetsGlassBoxFor() throws IOException {
    Module app = module("app");
    source(app, "test", true, "com/acme/CalcTest.java", CALC_TEST);
    ModuleRootModificationUtil.addDependency(app, core);
    ModuleRootModificationUtil.addDependency(app, annotations);

    assertEquals(List.of("state"), errors(app));
    assertTrue(
        fixes().toString(),
        fixes().contains("Open 'Calc.state' for this test class with @GlassBoxFor"));
    assertFalse(fixes().contains("Open 'Calc.state' for tests with @GlassBox"));
  }

  public void testCompletionOffersAnotherModulesMemberAsNotOpened() throws IOException {
    Module app = module("app");
    source(
        app,
        "test",
        true,
        "com/acme/CalcTest.java",
        "package com.acme; class CalcTest { void use(Calc calc) { calc.<caret> } }");
    ModuleRootModificationUtil.addDependency(app, core);
    ModuleRootModificationUtil.addDependency(app, annotations);

    open(app);
    myFixture.complete(CompletionType.BASIC);
    LookupElement[] items = myFixture.getLookupElements();
    LookupElement state = null;
    for (LookupElement item : items) {
      if ("state".equals(item.getLookupString())) {
        state = item;
      }
    }
    assertNotNull(state);
    LookupElementPresentation presentation = new LookupElementPresentation();
    state.renderElement(presentation);
    assertTrue(
        presentation.getTailText(),
        presentation.getTailText().contains("not opened: choosing it opens it with @GlassBoxFor"));
  }

  public void testATestInTheSameModuleIsAllowed() throws IOException {
    source(core, "test", true, "com/acme/CalcTest.java", CALC_TEST);

    assertEquals(List.of(), errors(core));
  }

  public void testATestModuleOfTheProductionModuleIsAllowed() throws IOException {
    Module test = module("core.test");
    source(test, "test", true, "com/acme/CalcTest.java", CALC_TEST);
    ModuleRootModificationUtil.addDependency(test, core);
    ModuleRootModificationUtil.addDependency(test, annotations);
    WriteAction.runAndWait(
        () -> TestModuleProperties.getInstance(test).setProductionModuleName("core"));

    assertEquals(List.of(), errors(test));
  }

  public void testASuiteOfTheSameGradleProjectIsAllowed() throws IOException {
    Module suite = module("core.integrationTest");
    source(suite, "test", true, "com/acme/CalcTest.java", CALC_TEST);
    ModuleRootModificationUtil.addDependency(suite, core);
    ModuleRootModificationUtil.addDependency(suite, annotations);
    link(core, "/builds/core");
    link(suite, "/builds/core");

    assertEquals(List.of(), errors(suite));
  }

  public void testASuiteOfAnotherGradleProjectKeepsTheError() throws IOException {
    Module suite = module("app.integrationTest");
    source(suite, "test", true, "com/acme/CalcTest.java", CALC_TEST);
    ModuleRootModificationUtil.addDependency(suite, core);
    ModuleRootModificationUtil.addDependency(suite, annotations);
    link(core, "/builds/core");
    link(suite, "/builds/app");

    assertEquals(List.of("state"), errors(suite));
  }

  private static void link(Module module, String projectPath) {
    ExternalSystemModulePropertyManager.getInstance(module).setLinkedProjectPath(projectPath);
  }

  private List<String> errors(Module module) {
    open(module);
    String text = myFixture.getEditor().getDocument().getText();
    return myFixture.doHighlighting(HighlightSeverity.ERROR).stream()
        .map((HighlightInfo info) -> text.substring(info.getStartOffset(), info.getEndOffset()))
        .toList();
  }

  private List<String> fixes() {
    myFixture
        .getEditor()
        .getCaretModel()
        .moveToOffset(myFixture.getEditor().getDocument().getText().indexOf("state") + 1);
    return myFixture.getAvailableIntentions().stream().map(IntentionAction::getText).toList();
  }

  private void open(Module module) {
    VirtualFile file = findFile(module, "test/com/acme/CalcTest.java");
    myFixture.configureFromExistingVirtualFile(file);
  }

  private VirtualFile findFile(Module module, String path) {
    return LocalFileSystem.getInstance()
        .refreshAndFindFileByNioFile(Path.of(myFixture.getTempDirPath(), module.getName(), path));
  }

  private Module module(String name) throws IOException {
    Path root = Path.of(myFixture.getTempDirPath(), name);
    Files.createDirectories(root);
    VirtualFile dir = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root);
    Module module = PsiTestUtil.addModule(getProject(), JavaModuleType.getModuleType(), name, dir);
    PsiTestUtil.removeAllRoots(module, null);
    PsiTestUtil.addContentRoot(module, dir);
    return module;
  }

  private void source(Module module, String root, boolean tests, String path, String source)
      throws IOException {
    Path dir = Path.of(myFixture.getTempDirPath(), module.getName(), root);
    Files.createDirectories(dir.resolve(path).getParent());
    Files.writeString(dir.resolve(path), source);
    VirtualFile rootFile = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir);
    PsiTestUtil.addSourceRoot(module, rootFile, tests);
  }
}
