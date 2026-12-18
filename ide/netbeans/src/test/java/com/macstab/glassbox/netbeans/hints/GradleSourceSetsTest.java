/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.List;
import java.util.function.Function;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

/**
 * A Gradle project in NetBeans: the tests have their own compile classpath, without the compileOnly
 * libraries of main, where glassbox-annotation usually is. The project decides.
 */
class GradleSourceSetsTest {

  private final FileObject root = FileUtil.createMemoryFileSystem().getRoot();

  @Test
  void theTestsOfAProjectWhoseMainCodeHasTheAnnotationUseGlassBox() throws IOException {
    FileObject main = FileUtil.createFolder(root, "shop/src/main/java");
    FileObject test = FileUtil.createFolder(root, "shop/src/test/java");
    FileObject calcTest = FileUtil.createData(test, "com/acme/CalcTest.java");

    assertThat(GlassBoxProject.uses(calcTest, main::equals, roots(main, test))).isTrue();
  }

  @Test
  void aProjectWithoutTheAnnotationAnywhereDoesNot() throws IOException {
    FileObject main = FileUtil.createFolder(root, "shop/src/main/java");
    FileObject test = FileUtil.createFolder(root, "shop/src/test/java");
    FileObject calcTest = FileUtil.createData(test, "com/acme/CalcTest.java");

    assertThat(GlassBoxProject.uses(calcTest, nothing(), roots(main, test))).isFalse();
  }

  @Test
  void aFileWithoutAProjectDecidesByItsOwnClasspath() throws IOException {
    FileObject file = FileUtil.createData(root, "Calc.java");

    assertThat(GlassBoxProject.uses(file, file::equals, f -> List.of())).isTrue();
    assertThat(GlassBoxProject.uses(file, nothing(), f -> List.of())).isFalse();
  }

  private static Function<FileObject, List<FileObject>> roots(FileObject... roots) {
    return file -> List.of(roots);
  }

  private static Predicate<FileObject> nothing() {
    return file -> false;
  }
}
