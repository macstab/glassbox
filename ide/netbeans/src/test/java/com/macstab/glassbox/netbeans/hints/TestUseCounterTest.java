/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;

class TestUseCounterTest {

  private static final String CALC =
      """
      package com.acme;
      import com.macstab.glassbox.GlassBox;
      public class Calc {
        @GlassBox private int state;
        @GlassBox private int step() { return state; }
        @GlassBox private int unused;
      }
      """;

  @TempDir Path dir;

  @Test
  void theGlyphCountsTheUsesInTheTestSources() throws Exception {
    HintTest.create();
    write("src/main/java/com/acme/Calc.java", CALC);
    write(
        "src/main/java/com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n");
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { calc.state = 1; return calc.state + calc.step(); }
        }
        """);
    write(
        "src/test/java/com/acme/other/OtherTest.java",
        "package com.acme.other;\nclass OtherTest { int step() { return 0; } }\n");
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    FileObject calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
    ClassPath mainSources = ClassPathSupport.createClassPath(mainRoot);
    List<DeclarationChecks.Opened> opened =
        DeclarationChecks.opened(new StandaloneProject(mainSources, null).parse(CALC, "Calc.java"));

    List<String> messages =
        TestUseCounter.withUses(calc, CALC, opened, List.of(testRoot), mainSources, null).stream()
            .map(DeclarationChecks.Opened::message)
            .toList();

    // OtherTest's own step() is not a use of Calc.step().
    assertThat(messages)
        .containsExactly(
            "Opened for tests by @GlassBox · 2 uses in tests",
            "Opened for tests by @GlassBox · 1 use in tests",
            "Opened for tests by @GlassBox · 0 uses in tests");
    assertThat(TestCode.isTestFolder(testRoot)).isTrue();
    assertThat(TestCode.isTestFolder(mainRoot)).isFalse();
  }

  @Test
  void aCancelledCountIsNullInsteadOfAPossiblyStaleResult() throws Exception {
    HintTest.create();
    write("src/main/java/com/acme/Calc.java", CALC);
    write(
        "src/main/java/com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n");
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    FileObject calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
    ClassPath mainSources = ClassPathSupport.createClassPath(mainRoot);
    List<DeclarationChecks.Opened> opened =
        DeclarationChecks.opened(new StandaloneProject(mainSources, null).parse(CALC, "Calc.java"));

    List<DeclarationChecks.Opened> result =
        TestUseCounter.withUses(
            calc, CALC, opened, List.of(testRoot), mainSources, null, () -> true);

    assertThat(result).isNull();
  }

  private static final String SMALL_CALC =
      """
      package com.acme;
      import com.macstab.glassbox.GlassBox;
      public class Calc {
        @GlassBox private int state;
      }
      """;

  @Test
  void aChangedTestFileIsNotCountedFromTheCacheOfAnEarlierUnchangedOne() throws Exception {
    HintTest.create();
    write("src/main/java/com/acme/Calc.java", SMALL_CALC);
    write(
        "src/main/java/com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n");
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    FileObject calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
    ClassPath mainSources = ClassPathSupport.createClassPath(mainRoot);
    List<DeclarationChecks.Opened> opened =
        DeclarationChecks.opened(
            new StandaloneProject(mainSources, null).parse(SMALL_CALC, "Calc.java"));
    // Caches this test file's parse under its first size and last-modified time.
    TestUseCounter.withUses(calc, SMALL_CALC, opened, List.of(testRoot), mainSources, null);

    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state + calc.state; }
        }
        """);
    FileUtil.refreshFor(dir.resolve("src/test/java/com/acme/other/CalcTest.java").toFile());

    List<String> messages =
        TestUseCounter.withUses(calc, SMALL_CALC, opened, List.of(testRoot), mainSources, null)
            .stream()
            .map(DeclarationChecks.Opened::message)
            .toList();

    assertThat(messages).containsExactly("Opened for tests by @GlassBox · 2 uses in tests");
  }

  @Test
  void anUnchangedTestFileIsCountedFromTheCache() throws Exception {
    HintTest.create();
    write("src/main/java/com/acme/Calc.java", SMALL_CALC);
    write(
        "src/main/java/com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n");
    String once =
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state + 1111111111; }
        }
        """;
    String twice =
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state + calc.state; }
        }
        """;
    assertThat(twice).hasSameSizeAs(once);
    write("src/test/java/com/acme/other/CalcTest.java", once);
    Path testPath = dir.resolve("src/test/java/com/acme/other/CalcTest.java");
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    FileObject calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
    ClassPath mainSources = ClassPathSupport.createClassPath(mainRoot);
    List<DeclarationChecks.Opened> opened =
        DeclarationChecks.opened(
            new StandaloneProject(mainSources, null).parse(SMALL_CALC, "Calc.java"));
    TestUseCounter.withUses(calc, SMALL_CALC, opened, List.of(testRoot), mainSources, null);
    // The same size and time stamp: to the cache, the file has not changed.
    java.nio.file.attribute.FileTime stamp = Files.getLastModifiedTime(testPath);
    write("src/test/java/com/acme/other/CalcTest.java", twice);
    Files.setLastModifiedTime(testPath, stamp);
    FileUtil.refreshFor(testPath.toFile());

    List<String> messages =
        TestUseCounter.withUses(calc, SMALL_CALC, opened, List.of(testRoot), mainSources, null)
            .stream()
            .map(DeclarationChecks.Opened::message)
            .toList();

    assertThat(messages).containsExactly("Opened for tests by @GlassBox · 1 use in tests");
  }

  @Test
  void aMemberOpenedLaterIsCountedInATestFileThatWasCachedBeforeIt() throws Exception {
    HintTest.create();
    write("src/main/java/com/acme/Calc.java", SMALL_CALC);
    write(
        "src/main/java/com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n");
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state + calc.step(); }
        }
        """);
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    FileObject calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
    ClassPath mainSources = ClassPathSupport.createClassPath(mainRoot);
    List<DeclarationChecks.Opened> opened =
        DeclarationChecks.opened(
            new StandaloneProject(mainSources, null).parse(SMALL_CALC, "Calc.java"));
    // The test file is cached while step() does not exist yet.
    TestUseCounter.withUses(calc, SMALL_CALC, opened, List.of(testRoot), mainSources, null);

    String extended =
        SMALL_CALC.replace(
            "@GlassBox private int state;",
            "@GlassBox private int state;\n  @GlassBox private int step() { return 1; }");
    write("src/main/java/com/acme/Calc.java", extended);
    FileUtil.refreshFor(dir.resolve("src/main/java/com/acme/Calc.java").toFile());
    List<DeclarationChecks.Opened> extendedOpened =
        DeclarationChecks.opened(
            new StandaloneProject(mainSources, null).parse(extended, "Calc.java"));

    List<String> messages =
        TestUseCounter.withUses(
                calc, extended, extendedOpened, List.of(testRoot), mainSources, null)
            .stream()
            .map(DeclarationChecks.Opened::message)
            .toList();

    assertThat(messages)
        .containsExactly(
            "Opened for tests by @GlassBox · 1 use in tests",
            "Opened for tests by @GlassBox · 1 use in tests");
  }

  /**
   * The editor counts on every keystroke, before the main file is saved, while the test file is
   * parsed against the saved one: saving it must not leave the count made against the old one.
   */
  @Test
  void aMemberTypedInTheEditorIsCountedOnceTheMainFileIsSaved() throws Exception {
    HintTest.create();
    write("src/main/java/com/acme/Calc.java", SMALL_CALC);
    write(
        "src/main/java/com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n");
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state + calc.step(); }
        }
        """);
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    FileObject calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
    ClassPath mainSources = ClassPathSupport.createClassPath(mainRoot);
    String typed =
        SMALL_CALC.replace(
            "@GlassBox private int state;",
            "@GlassBox private int state;\n  @GlassBox private int step() { return 1; }");
    List<DeclarationChecks.Opened> opened =
        DeclarationChecks.opened(
            new StandaloneProject(mainSources, null).parse(typed, "Calc.java"));
    // Typed, not saved yet: the test file sees no step() and is cached so.
    TestUseCounter.withUses(calc, typed, opened, List.of(testRoot), mainSources, null);

    write("src/main/java/com/acme/Calc.java", typed);
    FileUtil.refreshFor(dir.resolve("src/main/java/com/acme/Calc.java").toFile());

    List<String> messages =
        TestUseCounter.withUses(calc, typed, opened, List.of(testRoot), mainSources, null).stream()
            .map(DeclarationChecks.Opened::message)
            .toList();

    assertThat(messages)
        .containsExactly(
            "Opened for tests by @GlassBox · 1 use in tests",
            "Opened for tests by @GlassBox · 1 use in tests");
  }

  @Test
  void theCacheDropsTheEntryOfADeletedTestFile() throws Exception {
    HintTest.create();
    write("src/main/java/com/acme/Calc.java", SMALL_CALC);
    write(
        "src/main/java/com/macstab/glassbox/GlassBox.java",
        "package com.macstab.glassbox;\npublic @interface GlassBox { String value() default \"\"; }\n");
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);
    FileObject mainRoot = toFileObject(dir.resolve("src/main/java"));
    FileObject testRoot = toFileObject(dir.resolve("src/test/java"));
    FileObject calc = toFileObject(dir.resolve("src/main/java/com/acme/Calc.java"));
    FileObject test = toFileObject(dir.resolve("src/test/java/com/acme/other/CalcTest.java"));
    ClassPath mainSources = ClassPathSupport.createClassPath(mainRoot);
    List<DeclarationChecks.Opened> opened =
        DeclarationChecks.opened(
            new StandaloneProject(mainSources, null).parse(SMALL_CALC, "Calc.java"));

    TestUseCounter.withUses(calc, SMALL_CALC, opened, List.of(testRoot), mainSources, null);
    assertThat(TestUseCounter.cached(test)).isTrue();

    test.delete();
    TestUseCounter.withUses(calc, SMALL_CALC, opened, List.of(testRoot), mainSources, null);

    assertThat(TestUseCounter.cached(test)).isFalse();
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
