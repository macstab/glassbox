/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.roots.LibraryOrderEntry;
import com.intellij.openapi.roots.ModuleRootManager;
import com.intellij.openapi.roots.OrderEntry;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.PsiTestUtil;

/**
 * A failed build of IntelliJ IDEA's own compiler with errors in the tests of a GlassBox module
 * explains why and where to hand the build to Gradle or Maven.
 */
public class NativeBuildNoticeTest extends GlassBoxTestCase {

  private static final String ANNOTATIONS = "glassbox-annotation";

  @Override
  protected void tearDown() throws Exception {
    try {
      for (OrderEntry entry : ModuleRootManager.getInstance(getModule()).getOrderEntries()) {
        if (entry instanceof LibraryOrderEntry library
            && ANNOTATIONS.equals(library.getLibraryName())
            && library.getLibrary() != null) {
          PsiTestUtil.removeLibrary(getModule(), library.getLibrary());
        }
      }
    } catch (Throwable e) {
      addSuppressedException(e);
    } finally {
      super.tearDown();
    }
  }

  public void testErrorsInTestsOfAGlassBoxModuleAreExplained() throws Exception {
    addAnnotationJar();
    VirtualFile test =
        myFixture.addFileToProject("test/a/CalcTest.java", "class CalcTest {}").getVirtualFile();

    assertTrue(NativeBuildNotice.inGlassBoxTests(getProject(), List.of(test)));
  }

  public void testErrorsInMainCodeAreNotExplained() throws Exception {
    addAnnotationJar();
    VirtualFile main = myFixture.addFileToProject("a/Calc.java", "class Calc {}").getVirtualFile();

    assertFalse(NativeBuildNotice.inGlassBoxTests(getProject(), List.of(main)));
  }

  public void testErrorsInTestsWithoutGlassBoxAreNotExplained() {
    VirtualFile test =
        myFixture.addFileToProject("test/a/CalcTest.java", "class CalcTest {}").getVirtualFile();

    assertFalse(NativeBuildNotice.inGlassBoxTests(getProject(), List.of(test)));
  }

  public void testEachModuleIsCheckedOnceHoweverManyFilesFailed() {
    List<VirtualFile> tests =
        List.of(
            myFixture.addFileToProject("test/a/ATest.java", "class ATest {}").getVirtualFile(),
            myFixture.addFileToProject("test/a/BTest.java", "class BTest {}").getVirtualFile(),
            myFixture.addFileToProject("test/a/CTest.java", "class CTest {}").getVirtualFile());
    List<Module> checked = new ArrayList<>();

    boolean explained =
        NativeBuildNotice.inGlassBoxTests(
            getProject(),
            tests,
            module -> {
              checked.add(module);
              return false;
            });

    assertFalse(explained);
    assertEquals(List.of(getModule()), checked);
  }

  public void testTheNotificationGroupIsRegistered() {
    assertNotNull(
        NotificationGroupManager.getInstance().getNotificationGroup(NativeBuildNotice.GROUP));
  }

  private void addAnnotationJar() throws Exception {
    Path dir = FileUtil.createTempDirectory("glassbox", "lib").toPath().toRealPath();
    Path jar = dir.resolve("glassbox-annotation-1.0.0.jar");
    // An empty jar: only its name tells that the module uses GlassBox.
    try (OutputStream out = Files.newOutputStream(jar)) {
      new JarOutputStream(out, new Manifest()).close();
    }
    PsiTestUtil.addLibrary(getModule(), ANNOTATIONS, dir.toString(), jar.getFileName().toString());
  }
}
