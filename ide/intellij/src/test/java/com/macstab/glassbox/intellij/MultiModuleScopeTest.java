/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.intellij.openapi.module.JavaModuleType;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiMember;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.builders.JavaModuleFixtureBuilder;
import com.intellij.testFramework.fixtures.JavaCodeInsightFixtureTestCase;

/**
 * The tests of a sibling module are test code by that module's own policy, not by the policy of the
 * module that declares the opened member: Find Usages reaches them with or without a policy.
 */
public class MultiModuleScopeTest extends JavaCodeInsightFixtureTestCase {

  @Override
  protected void tuneFixture(JavaModuleFixtureBuilder<?> moduleBuilder) {}

  private List<String> run(boolean corePolicy) throws IOException {
    Module annotations = module("annotations");
    source(
        annotations,
        "src",
        false,
        "com/macstab/glassbox/api/GlassBoxFor.java",
        "package com.macstab.glassbox.api; public @interface GlassBoxFor {"
            + " Class<?> type() default void.class; String[] methods() default {};"
            + " String reason() default \"\"; }");
    Module core = module("core");
    source(
        core,
        "src",
        false,
        "com/acme/Calc.java",
        "package com.acme; public class Calc { private int secret() { return 1; } }");
    source(core, "test", true, "com/acme/CoreTest.java", "package com.acme; class CoreTest {}");
    if (corePolicy) {
      Path p = Path.of(myFixture.getTempDirPath(), "core", "build", "glassbox", "policy.json");
      Files.createDirectories(p.getParent());
      Files.writeString(p, "{\"testSourceRoots\": [\"test\"]}");
    }
    Module app = module("app");
    source(
        app,
        "test",
        true,
        "com/acme/other/SecretTest.java",
        "package com.acme.other; import com.macstab.glassbox.api.GlassBoxFor;"
            + " @GlassBoxFor(type = com.acme.Calc.class, methods = \"secret\", reason = \"why\")"
            + " class SecretTest { int use(com.acme.Calc calc) { return calc.secret(); } }");
    ModuleRootModificationUtil.addDependency(app, core);
    ModuleRootModificationUtil.addDependency(app, annotations);
    PsiMember secret = myFixture.findClass("com.acme.Calc").findMethodsByName("secret", false)[0];
    return myFixture.findUsages(secret).stream().map(u -> u.getVirtualFile().getName()).toList();
  }

  public void testTheTestsOfASiblingModuleAreFoundWithoutAPolicy() throws IOException {
    assertEquals(List.of("SecretTest.java"), run(false));
  }

  public void testTheTestsOfASiblingModuleAreFoundWhenOnlyTheMembersModuleHasAPolicy()
      throws IOException {
    assertEquals(List.of("SecretTest.java"), run(true));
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
