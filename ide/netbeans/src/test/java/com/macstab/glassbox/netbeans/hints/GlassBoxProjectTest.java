/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;

import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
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

  private FileObject file(String name) throws Exception {
    File file = new File(new File(getWorkDir(), "src"), name);
    FileUtil.refreshFor(file.getParentFile());
    return FileUtil.toFileObject(FileUtil.normalizeFile(file));
  }
}
