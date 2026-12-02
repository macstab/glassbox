/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

class NotOpenedCompletionTest {

  private static final String CALC =
      """
      package com.acme;
      import com.macstab.glassbox.GlassBox;
      public class Calc {
        @GlassBox private int opened;
        private int state;
        private int twice(int value) { return 2 * value; }
        public int visible;
      }
      """;

  private static final String TEST =
      """
      package com.acme.other;
      class CalcTest {
        int use(com.acme.Calc calc) { return calc.st; }
      }
      """;

  @TempDir Path dir;

  @Test
  void offersTheMembersNotOpenedYetThatMatchWhatWasTyped() throws Exception {
    Fixture fixture = new Fixture();
    int caret = TEST.indexOf("calc.st") + "calc.st".length();

    assertThat(NotOpenedCompletion.items(fixture.test, TEST, caret, fixture.project()))
        .extracting(item -> item.member().name() + item.member().parameters())
        .containsExactly("state");
    assertThat(
            NotOpenedCompletion.items(
                fixture.test, TEST, TEST.indexOf("calc.st") + "calc.".length(), fixture.project()))
        .extracting(item -> item.member().name() + item.member().parameters())
        .containsExactlyInAnyOrder("state", "twice(int)");
  }

  @Test
  void choosingAMemberOpensItLikeTheQuickFix() throws Exception {
    Fixture fixture = new Fixture();
    String chosen = TEST.replace("calc.st;", "calc.state;");

    Map<FileObject, String> texts =
        NotOpenedCompletion.opening(
            fixture.test,
            chosen,
            chosen.indexOf("calc.state") + "calc.".length(),
            fixture.project());

    assertThat(texts).containsKey(fixture.calc);
    assertThat(texts.get(fixture.calc))
        .contains("@GlassBox(\"used directly by CalcTest\") private int state;");
  }

  @Test
  void findsTheDotBeforeTheCaret() {
    assertThat(NotOpenedCompletion.dotBefore("return calc.", 12)).isEqualTo(11);
    assertThat(NotOpenedCompletion.dotBefore("return calc.st", 14)).isEqualTo(11);
    assertThat(NotOpenedCompletion.dotBefore("return calc", 11)).isEqualTo(-1);
  }

  private final class Fixture {
    final FileObject mainRoot;
    final FileObject testRoot;
    final FileObject calc;
    final FileObject test;

    Fixture() throws Exception {
      HintTest.create();
      write("src/main/java/com/acme/Calc.java", CALC);
      write(
          "src/main/java/com/macstab/glassbox/GlassBox.java",
          "package com.macstab.glassbox;\n"
              + "public @interface GlassBox { String value() default \"\"; }\n");
      write("src/test/java/com/acme/other/CalcTest.java", TEST);
      mainRoot = toFileObject(dir.resolve("src/main/java"));
      testRoot = toFileObject(dir.resolve("src/test/java"));
      calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
      test = toFileObject(dir.resolve("src/test/java/com/acme/other/CalcTest.java"));
    }

    StandaloneProject project() {
      return new StandaloneProject(ClassPathSupport.createClassPath(mainRoot, testRoot), null);
    }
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
