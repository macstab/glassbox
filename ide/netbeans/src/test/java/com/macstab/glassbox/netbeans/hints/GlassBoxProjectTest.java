/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;

import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.api.java.source.ClasspathInfo;
import org.netbeans.api.java.source.JavaSource;
import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

/** The guard that keeps the plugin out of projects without GlassBox. */
public class GlassBoxProjectTest extends NbTestCase {

  public GlassBoxProjectTest(String name) {
    super(name);
  }

  public void testAProjectWithTheAnnotationsUsesGlassBox() throws Exception {
    HintTest.create()
        .input(
            "src/main/java/com/macstab/glassbox/GlassBox.java",
            "package com.macstab.glassbox;\npublic @interface GlassBox {}\n")
        .input("src/test/java/com/acme/CalcTest.java", "package com.acme;\nclass CalcTest {}\n");

    assertTrue(GlassBoxProject.uses(file("src/test/java/com/acme/CalcTest.java")));
  }

  public void testAProjectWithoutTheAnnotationsDoesNot() throws Exception {
    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", "package com.acme;\nclass CalcTest {}\n");

    assertFalse(GlassBoxProject.uses(file("src/test/java/com/acme/CalcTest.java")));
  }

  public void testTheAnnotationsCompiledIntoALibraryCount() throws Exception {
    HintTest.create();
    FileObject classes = FileUtil.createMemoryFileSystem().getRoot();
    FileUtil.createData(classes, "com/macstab/glassbox/api/GlassBoxFor.class");
    FileObject other = FileUtil.createMemoryFileSystem().getRoot();
    FileUtil.createData(other, "com/acme/Calc.class");

    assertTrue(GlassBoxProject.onClasspath(ClassPathSupport.createClassPath(classes), null));
    assertFalse(GlassBoxProject.onClasspath(ClassPathSupport.createClassPath(other), null));
    assertFalse("a file outside any project", GlassBoxProject.onClasspath(null, null));
  }

  public void testCodeWithoutAFileIsNoTestCode() throws Exception {
    HintTest.create();
    boolean[] inTests = {true};

    JavaSource.create(ClasspathInfo.create(ClassPath.EMPTY, ClassPath.EMPTY, ClassPath.EMPTY))
        .runUserActionTask(controller -> inTests[0] = GlassBoxProject.inTests(controller), true);

    assertFalse(inTests[0]);
  }

  private FileObject file(String name) throws Exception {
    File file = new File(new File(getWorkDir(), "src"), name);
    FileUtil.refreshFor(file.getParentFile());
    return FileUtil.toFileObject(FileUtil.normalizeFile(file));
  }
}
