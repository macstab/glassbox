/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import javax.swing.text.StyledDocument;

import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.netbeans.api.java.classpath.ClassPath;
import org.netbeans.modules.java.hints.test.Utilities;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.classpath.support.ClassPathSupport;
import org.openide.cookies.EditorCookie;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;
import org.openide.loaders.DataObject;
import org.openide.util.Lookup;
import org.openide.util.lookup.Lookups;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;

/**
 * Exercises {@link StandaloneProject} and {@code glassbox-jdt-fixes} directly (no {@code HintTest},
 * no NetBeans {@code ClassPathProvider}), the same way the hints do it, and asserts the exact
 * applied output: the port of {@code GlassBoxFixesTest} (Eclipse) that needs real applied text,
 * which {@code HintTest}'s own {@code applyFix} cannot do outside a running IDE (see {@code
 * OpenForTestsTest} and {@code ReflectionHintTest} for why).
 */
class StandaloneProjectTest {

  private static final String ANNOTATIONS =
      """
      package com.macstab.glassbox;
      public @interface GlassBox { String value() default ""; }
      """;

  private static final String API =
      """
      package com.macstab.glassbox.api;
      public @interface GlassBoxFor {
        Class<?> type() default void.class;
        String typeName() default "";
        String[] methods() default {};
        String[] fields() default {};
        String[] constructors() default {};
        String[] types() default {};
        String reason() default "";
      }
      """;

  private static final String CALC =
      """
      package com.acme;
      public class Calc {
        private int state;
        private static int created;
        private Calc(int state) { this.state = state; }
        public Calc() {}
        private int twice(int value) { return 2 * value; }
        private int twice(String value) { return 2; }
        private static String name() { return "calc"; }
        private static class Rate { private Rate() {} }
        private enum Mode { FAST, SAFE }
      }
      """;

  private static final String CLIENT =
      """
      package com.acme.sdk;
      public class Client {
        private int retries;
        private String url;
        private Client(String url) { this.url = url; }
        public Client() {}
        private void reset() {}
      }
      """;

  private static final String SPRING =
      """
      package org.springframework.test.util;
      public abstract class ReflectionTestUtils {
        public static void setField(Object target, String name, Object value) {}
        public static Object getField(Object target, String name) { return null; }
        public static <T> T invokeMethod(Object target, String name, Object... args) { return null; }
      }
      """;

  private static final String WHITEBOX =
      """
      package org.powermock.reflect;
      public class Whitebox {
        public static void setInternalState(Object target, String name, Object value) {}
      }
      """;

  private static final String COMMONS =
      """
      package org.apache.commons.lang3.reflect;
      public class FieldUtils {
        public static void writeField(Object target, String name, Object value, boolean force) {}
      }
      """;

  private static final String UNNAMED_VARIABLE_TEST =
      """
      package com.acme.other;
      class CalcTest {
        record P(int x, int y) {}
        int use(com.acme.Calc calc, Object o) {
          if (o instanceof P(int x, _)) { }
          return calc.state;
        }
      }
      """;

  private static final String UNNAMED_PATTERN =
      """
      package com.acme.other;
      class A {
        record P(int x, int y) {}
        boolean f(Object o) { return o instanceof P(_, _); }
      }
      """;

  @TempDir Path dir;

  private Path src;

  private Project project(String... libraryFiles) throws Exception {
    // Triggers the NetBeans filesystem bootstrap (masterfs' local filesystem mapping) that
    // FileUtil.toFileObject needs; HintTest's own constructor is the simplest public way to do
    // this outside a running IDE.
    HintTest.create();
    // The real path: on Windows the temp directory has an 8.3 short name (RUNNER~1), and NetBeans
    // hands back the long one, which the results are looked up by.
    src = Files.createDirectories(dir.resolve("src")).toRealPath();
    write("main/com/acme/Calc.java", CALC);
    write("main/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);
    write("test/com/macstab/glassbox/api/GlassBoxFor.java", API);
    write("test/org/springframework/test/util/ReflectionTestUtils.java", SPRING);
    write("test/org/powermock/reflect/Whitebox.java", WHITEBOX);
    write("test/org/apache/commons/lang3/reflect/FieldUtils.java", COMMONS);
    FileObject mainRoot = toFileObject(src.resolve("main"));
    FileObject testRoot = toFileObject(src.resolve("test"));
    ClassPath sourcePath = ClassPathSupport.createClassPath(mainRoot, testRoot);
    ClassPath compilePath =
        libraryFiles.length == 0 ? null : ClassPathSupport.createClassPath(libraryRoot());
    return new Project(new StandaloneProject(sourcePath, compilePath));
  }

  @Test
  void twoForksOfOneProjectKeepTheirEditsApart() throws Exception {
    Project project = project();
    write(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
          int created() { return com.acme.Calc.created; }
        }
        """);
    Path testFile = src.resolve("test/com/acme/other/CalcTest.java");
    String source = Files.readString(testFile, StandardCharsets.UTF_8);
    CompilationUnit unit = project.standalone.parseAnchor(toFileObject(testFile), source);
    StandaloneProject first = project.standalone.fork();
    StandaloneProject second = project.standalone.fork();

    String opensState =
        calcText(
            first,
            first.apply(
                GlassBoxFixes.forAccessError(unit, source, source.indexOf("state;") + 1, 0, first)
                    .get(0)));
    String opensCreated =
        calcText(
            second,
            second.apply(
                GlassBoxFixes.forAccessError(
                        unit, source, source.indexOf("created;") + 1, 0, second)
                    .get(0)));

    assertThat(opensState)
        .contains("@GlassBox(\"\") private int state;")
        .contains("  private static int created;");
    assertThat(opensCreated)
        .contains("@GlassBox(\"\") private static int created;")
        .contains("  private int state;");
  }

  private static String calcText(StandaloneProject project, Map<FileObject, String> applied) {
    return applied.entrySet().stream()
        .filter(entry -> entry.getKey().getNameExt().equals("Calc.java"))
        .findFirst()
        .orElseThrow()
        .getValue();
  }

  @Test
  void aTypeIsFoundByNameOnlyInTheFileThatDeclaresItsPackage() throws Exception {
    HintTest.create();
    Path root = Files.createDirectories(dir.resolve("flat")).toRealPath();
    Files.createDirectories(root.resolve("a"));
    Files.createDirectories(root.resolve("b"));
    Files.writeString(root.resolve("a/Calc.java"), "package com.other;\npublic class Calc {}\n");
    Files.writeString(root.resolve("b/Calc.java"), "package com.acme;\npublic class Calc {}\n");
    StandaloneProject project =
        new StandaloneProject(ClassPathSupport.createClassPath(toFileObject(root)), null);

    FileObject found = project.declaringFile("com.acme.Calc");

    assertThat(found).isNotNull();
    assertThat(found.getPath()).endsWith("b/Calc.java");
    assertThat(project.declaringFile("com.third.Calc")).isNull();
  }

  private FileObject libraryRoot() throws Exception {
    Path librarySrc = Files.createDirectories(dir.resolve("libsrc"));
    Path libraryClasses = Files.createDirectories(dir.resolve("libclasses"));
    Path clientFile = librarySrc.resolve("com/acme/sdk/Client.java");
    Files.createDirectories(clientFile.getParent());
    Files.writeString(clientFile, CLIENT, StandardCharsets.UTF_8);
    var compiler = javax.tools.ToolProvider.getSystemJavaCompiler();
    int result =
        compiler.run(null, null, null, "-d", libraryClasses.toString(), clientFile.toString());
    if (result != 0) {
      throw new IllegalStateException("library did not compile");
    }
    return toFileObject(libraryClasses);
  }

  private void write(String relative, String content) throws Exception {
    Path file = src.resolve(relative);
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

  /** The test unit, parsed and ready for {@code GlassBoxFixes}. */
  private final class Project {
    private final StandaloneProject standalone;

    Project(StandaloneProject standalone) {
      this.standalone = standalone;
    }

    Map<String, String> accessFix(String testRelativePath, String marker) throws Exception {
      return run(testRelativePath, marker, true);
    }

    Map<String, String> reflectionFix(String testRelativePath, String marker) throws Exception {
      return run(testRelativePath, marker, false);
    }

    /** The access fix at {@code index}: 1 is "only for <TestClass>". */
    Map<String, String> accessFix(String testRelativePath, String marker, int index)
        throws Exception {
      return run(testRelativePath, marker, true, index);
    }

    private Map<String, String> run(String testRelativePath, String marker, boolean access)
        throws Exception {
      return run(testRelativePath, marker, access, 0);
    }

    private Map<String, String> run(
        String testRelativePath, String marker, boolean access, int index) throws Exception {
      Path testFile = src.resolve(testRelativePath);
      String source = Files.readString(testFile, StandardCharsets.UTF_8);
      FileObject fileObject = toFileObject(testFile);
      CompilationUnit unit = standalone.parseAnchor(fileObject, source);
      int offset = source.indexOf(marker);
      if (offset < 0) {
        throw new AssertionError("marker not found: " + marker);
      }
      List<GlassBoxFixes.Fix> fixes =
          access
              ? GlassBoxFixes.forAccessError(unit, source, offset + 1, 0, standalone)
              : GlassBoxFixes.forReflection(unit, source, offset + 1, standalone);
      assertThat(fixes).as("a fix at " + marker).hasSizeGreaterThan(index);
      Map<FileObject, String> applied = standalone.apply(fixes.get(index));
      Map<String, String> result = new java.util.LinkedHashMap<>();
      for (var entry : applied.entrySet()) {
        result.put(
            src.relativize(FileUtil.toFile(entry.getKey()).toPath())
                .toString()
                .replace(File.separatorChar, '/'),
            entry.getValue());
      }
      return result;
    }
  }

  @Test
  void readsThePolicyTheBuildWroteForTheProject() throws Exception {
    Project project = project();
    Files.createDirectories(dir.resolve("build/glassbox"));
    Files.writeString(
        dir.resolve("build/glassbox/policy.json"),
        PolicyJson.write(Policy.builder().requiredAttributes(List.of("value", "until")).build()),
        StandardCharsets.UTF_8);

    assertThat(project.standalone.policy().requiredAttributes()).containsExactly("value", "until");
  }

  @Test
  void theOpenFixInsertsThePlaceholdersThePolicyRequires() throws Exception {
    Project project = project();
    requireAttributes("value", "until");
    write(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);

    Map<String, String> result = project.accessFix("test/com/acme/other/CalcTest.java", "state;");

    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(value = \"\", until = \"\") private int state;")
        .doesNotContain("used directly by");
  }

  @Test
  void theOpenFixAcceptsAFrameworkConflict() throws Exception {
    Project project = project();
    write(
        "main/org/springframework/stereotype/Component.java",
        "package org.springframework.stereotype; public @interface Component {}");
    write(
        "main/com/acme/Calc.java",
        """
        package com.acme;
        @org.springframework.stereotype.Component
        public class Calc {
          private int state;
        }
        """);
    write(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);

    Map<String, String> result = project.accessFix("test/com/acme/other/CalcTest.java", "state;");

    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(value = \"\", accept = GlassBox.FRAMEWORK) private int state;");
  }

  @Test
  void theReflectionRewriteNeverAcceptsAnOverridingSubclassOnItsOwn() throws Exception {
    Project project = project();
    write(
        "main/com/acme/Calc.java",
        """
        package com.acme;
        public class Calc {
          private int twice(int value) { return 2 * value; }
          int quadruple(int value) { return twice(twice(value)); }
        }
        """);
    write(
        "main/com/acme/FastCalc.java",
        """
        package com.acme;
        class FastCalc extends Calc {
          int twice(int value) { return value << 1; }
        }
        """);
    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          Object test(Calc calc) { return ReflectionTestUtils.invokeMethod(calc, "twice", 21); }
        }
        """);

    Map<String, String> result =
        project.reflectionFix("test/com/acme/CalcTest.java", "invokeMethod");

    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private int twice(int value)");
  }

  @Test
  void aNewGlassBoxForGetsAnEmptyReasonWhenThePolicyRequiresOne() throws Exception {
    Project project = project("library");
    requireAttributes("value");
    write(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        class ClientTest {
          Client client = new Client();
          void use() { client.reset(); }
        }
        """);

    Map<String, String> result = project.accessFix("test/com/acme/ClientTest.java", "reset()");

    assertThat(result.get("test/com/acme/ClientTest.java"))
        .contains("reason = \"\"")
        .doesNotContain("used directly by");
  }

  /** Writes the policy of the build with these required attributes. */
  private void requireAttributes(String... attributes) throws Exception {
    Files.createDirectories(dir.resolve("build/glassbox"));
    Files.writeString(
        dir.resolve("build/glassbox/policy.json"),
        PolicyJson.write(Policy.builder().requiredAttributes(List.of(attributes)).build()),
        StandardCharsets.UTF_8);
  }

  @Test
  void theFixOnlyForTheTestClassWritesOneAnnotation() throws Exception {
    Project project = project();
    write(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);

    Map<String, String> result =
        project.accessFix("test/com/acme/other/CalcTest.java", "state;", 1);

    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(value = \"\", testClasses = \"CalcTest\") private int state;")
        .doesNotContain("@GlassBox(\"used directly by CalcTest\")");
  }

  @Test
  void aTestThatUsesAnUnnamedVariableStillGetsTheOpenFixAtTheProjectsSourceLevel()
      throws Exception {
    Project project = project();
    write("test/com/acme/other/CalcTest.java", UNNAMED_VARIABLE_TEST);
    HintTest.create().sourceLevel("25");

    Map<String, String> result = project.accessFix("test/com/acme/other/CalcTest.java", "state;");

    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private int state;");
  }

  @Test
  void aFileIsParsedAtItsProjectsSourceLevelNotAtANewerOne() throws Exception {
    Project project = project();
    FileObject file = unnamedPatternFile();
    HintTest.create().sourceLevel("17");

    assertThat(project.standalone.parse(UNNAMED_PATTERN, file).getProblems()).isNotEmpty();
  }

  @Test
  void anUnknownSourceLevelFallsBackToTheNewestLevelTheCompilerSupports() {
    assertThat(StandaloneProject.complianceOf(null))
        .isEqualTo(JavaCore.latestSupportedJavaVersion());
    assertThat(StandaloneProject.complianceOf("17")).isEqualTo("17");
  }

  @Test
  void aSourceTextWithoutAFileIsParsedAtTheNewestLevelTheCompilerSupports() throws Exception {
    Project project = project();

    assertThat(project.standalone.parse(UNNAMED_PATTERN, "A.java").getProblems()).isEmpty();
  }

  private FileObject unnamedPatternFile() throws Exception {
    write("test/com/acme/other/A.java", UNNAMED_PATTERN);
    return toFileObject(src.resolve("test/com/acme/other/A.java"));
  }

  @Test
  void opensAMemberOfTheMainCodeWithGlassBox() throws Exception {
    Project project = project();
    write(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);

    Map<String, String> result = project.accessFix("test/com/acme/other/CalcTest.java", "state;");

    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("import com.macstab.glassbox.GlassBox;")
        .contains("@GlassBox(\"\") private int state;");
  }

  @Test
  void opensALibraryMemberOnTheFieldItIsReachedThrough() throws Exception {
    Project project = project("library");
    write(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        class ClientTest {
          Client client = new Client();
          void use() { client.reset(); }
        }
        """);

    Map<String, String> result = project.accessFix("test/com/acme/ClientTest.java", "reset();");

    assertThat(result.get("test/com/acme/ClientTest.java"))
        .contains("import com.macstab.glassbox.api.GlassBoxFor;")
        .contains("@GlassBoxFor(methods = \"reset\", reason = \"\") Client client = new Client();");
  }

  @Test
  void extendsAnExistingDeclarationAndDeclaresConstructorsOnTheClass() throws Exception {
    Project project = project("library");
    write(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(methods = "reset", reason = "retries") Client client = new Client();
          void use() { client.reset(); int r = client.retries; }
          Object create() { return new Client("x"); }
        }
        """);

    String extended =
        project
            .accessFix("test/com/acme/ClientTest.java", "retries;")
            .get("test/com/acme/ClientTest.java");
    String constructor =
        project
            .accessFix("test/com/acme/ClientTest.java", "Client(\"x\")")
            .get("test/com/acme/ClientTest.java");

    assertThat(extended)
        .contains("@GlassBoxFor(methods = \"reset\", fields = \"retries\", reason = \"retries\")");
    assertThat(constructor)
        .contains(
            "@GlassBoxFor(type = Client.class, constructors = \"\\\\(java\\\\.lang\\\\.String\\\\)\", reason = \"\")\nclass ClientTest");
  }

  @Test
  void rewritesSpringReflectionTestUtils() throws Exception {
    Project project = project();
    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          int test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 3);
            return (int) ReflectionTestUtils.getField(calc, "state");
          }
        }
        """);

    Map<String, String> result = project.reflectionFix("test/com/acme/CalcTest.java", "setField");

    assertThat(result.get("test/com/acme/CalcTest.java")).contains("calc.state = 3;");
    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private int state;");
  }

  @Test
  void rewritesGetFieldAndDropsTheCast() throws Exception {
    Project project = project();
    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          int test(Calc calc) {
            return (int) ReflectionTestUtils.getField(calc, "state");
          }
        }
        """);

    String result =
        project
            .reflectionFix("test/com/acme/CalcTest.java", "getField")
            .get("test/com/acme/CalcTest.java");

    assertThat(result).contains("return calc.state;").doesNotContain("ReflectionTestUtils");
  }

  @Test
  void rewritesStaticMethodsWhiteboxAndCommons() throws Exception {
    project();
    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.apache.commons.lang3.reflect.FieldUtils;
        import org.powermock.reflect.Whitebox;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          String test(Calc calc) throws Exception {
            Whitebox.setInternalState(calc, "state", 9);
            FieldUtils.writeField(calc, "state", 5, true);
            return ReflectionTestUtils.invokeMethod(Calc.class, "name");
          }
        }
        """);

    assertThat(
            project()
                .reflectionFix("test/com/acme/CalcTest.java", "setInternalState")
                .get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 9;");
    assertThat(
            project()
                .reflectionFix("test/com/acme/CalcTest.java", "writeField")
                .get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 5;");
    assertThat(
            project()
                .reflectionFix("test/com/acme/CalcTest.java", "invokeMethod")
                .get("test/com/acme/CalcTest.java"))
        .contains("return Calc.name();");
  }

  @Test
  void rewritesTheJdkFieldPattern() throws Exception {
    Project project = project();
    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import java.lang.reflect.Field;
        class CalcTest {
          int test(Calc calc) throws Exception {
            Field field = Calc.class.getDeclaredField("state");
            field.setAccessible(true);
            field.setInt(calc, 4);
            return (int) field.get(calc);
          }
        }
        """);

    String result =
        project
            .reflectionFix("test/com/acme/CalcTest.java", "getDeclaredField")
            .get("test/com/acme/CalcTest.java");

    assertThat(result)
        .contains("calc.state = 4;")
        .contains("return calc.state;")
        .doesNotContain("Field field")
        .doesNotContain("setAccessible")
        .doesNotContain("import java.lang.reflect.Field;");
  }

  @Test
  void rewritesTheJdkMethodAndConstructorPatterns() throws Exception {
    project();
    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import java.lang.reflect.Constructor;
        import java.lang.reflect.Method;
        class CalcTest {
          Object test(Calc calc) throws Exception {
            Method method = Calc.class.getDeclaredMethod("twice", int.class);
            method.setAccessible(true);
            return method.invoke(calc, 21);
          }
          Calc create() throws Exception {
            Constructor<Calc> constructor = Calc.class.getDeclaredConstructor(int.class);
            constructor.setAccessible(true);
            return constructor.newInstance(1);
          }
        }
        """);

    Map<String, String> method =
        project().reflectionFix("test/com/acme/CalcTest.java", "getDeclaredMethod");
    Map<String, String> constructor =
        project().reflectionFix("test/com/acme/CalcTest.java", "getDeclaredConstructor");

    assertThat(method.get("test/com/acme/CalcTest.java")).contains("return calc.twice(21);");
    assertThat(method.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private int twice(int value)");
    assertThat(constructor.get("test/com/acme/CalcTest.java")).contains("return new Calc(1);");
    assertThat(constructor.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private Calc(int state)");
  }

  @Test
  void rewritesPrivateNestedClassesAndEnums() throws Exception {
    project();
    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          Object rate() throws Exception {
            Class<?> type = Class.forName("com.acme.Calc$Rate");
            return type.getDeclaredConstructor().newInstance();
          }
          Object[] modes() throws Exception {
            Class<?> type = Class.forName("com.acme.Calc$Mode");
            return type.getEnumConstants();
          }
        }
        """);

    Map<String, String> rate = project().reflectionFix("test/com/acme/CalcTest.java", "Calc$Rate");
    Map<String, String> modes = project().reflectionFix("test/com/acme/CalcTest.java", "Calc$Mode");

    assertThat(rate.get("test/com/acme/CalcTest.java")).contains("return new Calc.Rate();");
    assertThat(rate.get("main/com/acme/Calc.java"))
        .contains(
            "@GlassBox(\"\")\n  private static class Rate { @GlassBox(\"\") private Rate() {} }");
    assertThat(modes.get("test/com/acme/CalcTest.java")).contains("return Calc.Mode.values();");
    assertThat(modes.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\")\n  private enum Mode");
  }

  @Test
  void unwrapsATryThatOnlyCaughtReflectionExceptions() throws Exception {
    Project project = project();
    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import java.lang.reflect.Field;
        class CalcTest {
          void test(Calc calc) {
            try {
              Field field = Calc.class.getDeclaredField("state");
              field.setAccessible(true);
              field.set(calc, 2);
            } catch (NoSuchFieldException | IllegalAccessException e) {
              throw new AssertionError(e);
            }
          }
        }
        """);

    String result =
        project
            .reflectionFix("test/com/acme/CalcTest.java", "getDeclaredField")
            .get("test/com/acme/CalcTest.java");

    assertThat(result).contains("calc.state = 2;").doesNotContain("try").doesNotContain("catch");
  }

  @Test
  void opensLibraryTargetsOfReflectionWithGlassBoxFor() throws Exception {
    Project project = project("library");
    write(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import org.springframework.test.util.ReflectionTestUtils;
        class ClientTest {
          Client client = new Client();
          void test() {
            ReflectionTestUtils.setField(client, "retries", 3);
          }
        }
        """);

    String result =
        project
            .reflectionFix("test/com/acme/ClientTest.java", "setField")
            .get("test/com/acme/ClientTest.java");

    assertThat(result)
        .contains("client.retries = 3;")
        .contains(
            "@GlassBoxFor(fields = \"retries\", reason = \"\") Client client = new Client();");
  }

  @Test
  void sessionForReadsTheOpenDocumentInsteadOfTheDiskCopy() throws Exception {
    Project project = project();
    FileObject calcFile = toFileObject(src.resolve("main/com/acme/Calc.java"));
    EditorCookie cookie = DataObject.find(calcFile).getLookup().lookup(EditorCookie.class);
    StyledDocument document = cookie.openDocument();
    String text = document.getText(0, document.getLength());
    int offset = text.indexOf("private int state;") + "private int state;".length();
    // An edit that never reaches disk: sessionFor must still see it.
    document.insertString(offset, "\n  private int extra;", null);
    write(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);

    Map<String, String> result = project.accessFix("test/com/acme/other/CalcTest.java", "state;");

    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private int state;")
        .contains("private int extra;");
  }

  @Test
  void sessionForDecodesWithTheFilesOwnEncodingInsteadOfHardcodedUtf8() throws Exception {
    Project project = project();
    String calcCp1252 =
        "package com.acme;\n"
            + "// café\n"
            + "public class Calc {\n"
            + "  private int state;\n"
            + "  private Calc(int state) { this.state = state; }\n"
            + "  public Calc() {}\n"
            + "}\n";
    Path calcFile = src.resolve("main/com/acme/Calc.java");
    Files.write(calcFile, calcCp1252.getBytes(Charset.forName("windows-1252")));
    FixedEncodingQueryImplementation.fileName = "Calc.java";
    FixedEncodingQueryImplementation.encoding = Charset.forName("windows-1252");
    write(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);

    Map<String, String> result;
    try {
      result = project.accessFix("test/com/acme/other/CalcTest.java", "state;");
    } finally {
      FixedEncodingQueryImplementation.fileName = null;
      FixedEncodingQueryImplementation.encoding = null;
    }

    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("// café")
        .contains("@GlassBox(\"\") private int state;")
        .doesNotContain("�");
  }

  /**
   * What NetBeans' Maven and Gradle support give a test file: SOURCE holds the test roots only, and
   * the project's own main classes come as compiled output on COMPILE. The main roots are still
   * source groups of the project.
   */
  @Test
  void ownMainClassesStayOpenableWhenTheTestFilesSourcePathHasOnlyTestRoots() throws Exception {
    HintTest.create();
    src = Files.createDirectories(dir.resolve("src")).toRealPath();
    write("main/com/acme/Calc.java", CALC);
    write("main/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);
    write("test/com/macstab/glassbox/api/GlassBoxFor.java", API);
    String test =
        "package com.acme;\nclass CalcTest {\n  int use(Calc calc) { return calc.state; }\n}\n";
    write("test/com/acme/CalcTest.java", test);
    Path classes = Files.createDirectories(dir.resolve("target/classes"));
    int compiled =
        javax.tools.ToolProvider.getSystemJavaCompiler()
            .run(
                null,
                null,
                null,
                "-d",
                classes.toString(),
                src.resolve("main/com/acme/Calc.java").toString(),
                src.resolve("main/com/macstab/glassbox/GlassBox.java").toString());
    assertThat(compiled).isZero();
    FileObject mainRoot = toFileObject(src.resolve("main"));
    FileObject testRoot = toFileObject(src.resolve("test"));
    StandaloneProject standalone =
        new StandaloneProject(
            StandaloneProject.sourcePathOf(
                ClassPathSupport.createClassPath(testRoot), List.of(mainRoot, testRoot)),
            ClassPathSupport.createClassPath(toFileObject(classes)));
    FileObject testFile = toFileObject(src.resolve("test/com/acme/CalcTest.java"));
    CompilationUnit unit = standalone.parseAnchor(testFile, test);

    var fixes = GlassBoxFixes.forAccessError(unit, test, test.indexOf("state;") + 1, 0, standalone);

    assertThat(fixes).isNotEmpty();
    assertThat(fixes.get(0).label()).contains("@GlassBox").doesNotContain("@GlassBoxFor");
    Map<FileObject, String> applied = standalone.apply(fixes.get(0));
    assertThat(applied).hasSize(1);
    var entry = applied.entrySet().iterator().next();
    assertThat(entry.getKey().getNameExt()).isEqualTo("Calc.java");
    assertThat(entry.getValue()).contains("@GlassBox(\"\") private int state;");
  }

  /**
   * What NetBeans' Maven and Gradle support give a module that depends on a sibling module: the
   * sibling's compiled output on COMPILE, and the query for the sources of a binary root maps it
   * back to the sibling's source root.
   */
  private StandaloneProject withSiblingModule(Predicate<FileObject> siblingUsesGlassBox)
      throws Exception {
    HintTest.create();
    src = Files.createDirectories(dir.resolve("src")).toRealPath();
    write("sibling/com/acme/Calc.java", CALC);
    write("sibling/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);
    write("test/com/macstab/glassbox/api/GlassBoxFor.java", API);
    write(
        "test/com/acme/other/CalcTest.java",
        "package com.acme.other;\nclass CalcTest {\n"
            + "  int use(com.acme.Calc calc) { return calc.state; }\n}\n");
    Path classes = Files.createDirectories(dir.resolve("sibling-target/classes")).toRealPath();
    int compiled =
        javax.tools.ToolProvider.getSystemJavaCompiler()
            .run(
                null,
                null,
                null,
                "-d",
                classes.toString(),
                src.resolve("sibling/com/acme/Calc.java").toString(),
                src.resolve("sibling/com/macstab/glassbox/GlassBox.java").toString());
    assertThat(compiled).isZero();
    FileObject classesRoot = toFileObject(classes);
    MappedSourceForBinaryQuery query = new MappedSourceForBinaryQuery();
    query.map(classesRoot, toFileObject(src.resolve("sibling")));
    ((Utilities.TestLookup) Lookup.getDefault())
        .setLookupsImpl(
            Lookups.fixed(query),
            Lookups.metaInfServices(StandaloneProjectTest.class.getClassLoader()));
    return new StandaloneProject(
        ClassPathSupport.createClassPath(toFileObject(src.resolve("test"))),
        ClassPathSupport.createClassPath(classesRoot),
        siblingUsesGlassBox);
  }

  @Test
  void aSiblingModuleThatUsesGlassBoxIsOpenedInItsOwnSource() throws Exception {
    StandaloneProject standalone = withSiblingModule(file -> true);
    Project project = new Project(standalone);

    Map<String, String> result = project.accessFix("test/com/acme/other/CalcTest.java", "state;");

    assertThat(result).containsOnlyKeys("sibling/com/acme/Calc.java");
    assertThat(result.get("sibling/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private int state;");
  }

  @Test
  void aSiblingModuleThatDoesNotUseGlassBoxIsOpenedFromTheTestClass() throws Exception {
    StandaloneProject standalone = withSiblingModule(file -> false);
    Project project = new Project(standalone);

    Map<String, String> result = project.accessFix("test/com/acme/other/CalcTest.java", "state;");

    assertThat(result).containsOnlyKeys("test/com/acme/other/CalcTest.java");
    assertThat(result.get("test/com/acme/other/CalcTest.java")).contains("@GlassBoxFor");
  }

  @Test
  void theOriginOfASiblingFileFollowsWhetherItsModuleUsesGlassBox() throws Exception {
    StandaloneProject with = withSiblingModule(file -> true);
    assertThat(with.originOf(with.declaringFile("com.acme.Calc")))
        .isEqualTo(com.macstab.glassbox.jdt.fixes.Openers.Origin.MAIN_SOURCE);

    StandaloneProject without = withSiblingModule(file -> false);
    assertThat(without.originOf(without.declaringFile("com.acme.Calc")))
        .isEqualTo(com.macstab.glassbox.jdt.fixes.Openers.Origin.LIBRARY);
  }
}
