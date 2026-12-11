/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

/** GlassBox: Find Reflection Usages lists the reflection of the test roots the rewrite replaces. */
class ReflectionUsageSearchTest {

  private static final String REFLECTION =
      """
      package com.acme;
      import org.springframework.test.util.ReflectionTestUtils;
      class %s {
        void test(Calc calc) {
          ReflectionTestUtils.setField(calc, "state", 3);
        }
      }
      """;

  @TempDir Path dir;

  @Test
  void listsEachReflectiveAccessOfTheTestRootsWithItsLine() throws Exception {
    HintTest.create();
    write(
        "src/main/java/com/acme/Calc.java",
        "package com.acme;\npublic class Calc { private int state; }\n");
    write("src/main/java/com/acme/Main.java", REFLECTION.formatted("Main"));
    write(
        "src/test/java/org/springframework/test/util/ReflectionTestUtils.java",
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
        }
        """);
    write("src/test/java/com/acme/CalcTest.java", REFLECTION.formatted("CalcTest"));
    write("src/test/java/com/acme/PlainTest.java", "package com.acme;\nclass PlainTest {}\n");
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));

    List<ReflectionUsageSearch.Found> found =
        ReflectionUsageSearch.in(
            List.of(mainRoot, testRoot),
            file ->
                new StandaloneProject(ClassPathSupport.createClassPath(mainRoot, testRoot), null));

    assertThat(found)
        .extracting(f -> f.file().getNameExt() + ":" + f.line() + ": " + f.message())
        .containsExactly(
            "CalcTest.java:5: Reflective access to 'Calc.state'; GlassBox turns it into plain Java"
                + " that the compiler checks");
  }

  private void write(String relative, String content) throws Exception {
    Path file = dir.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, content, StandardCharsets.UTF_8);
  }

  private static FileObject toFileObject(Path path) {
    FileUtil.refreshFor(path.toFile());
    FileObject file = FileUtil.toFileObject(FileUtil.normalizeFile(path.toFile()));
    if (file == null) {
      throw new AssertionError("no FileObject for " + path);
    }
    return file;
  }
}
