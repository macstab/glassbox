/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static com.macstab.glassbox.core.Bytecode.isPackagePrivate;
import static com.macstab.glassbox.core.Bytecode.isPrivate;
import static com.macstab.glassbox.core.Bytecode.isPublic;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.IntStream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.util.CheckClassAdapter;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.RuleId;

/** Covers every row of the semantics table for each supported {@code --release}. */
class TransformerSemanticsTest {

  static final Map<String, String> SOURCES =
      Map.of(
          "com/acme/Calc.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;
          import java.util.HashMap;
          import java.util.List;
          import java.util.Map;
          import java.util.function.Supplier;

          @GlassBox("top-level class")
          class Calc {
            @GlassBox("exercised by the test") private int counter;
            @GlassBox("exercised by the test") private static final String CONSTANT = "c";
            @GlassBox("exercised by the test") private final Map<String, List<Integer>> cache = new HashMap<>();
            @GlassBox("exercised by the test") protected static long total;
            private int untouched;

            @GlassBox("exercised by the test") private Calc(int start) { counter = start; }
            Calc() { this(0); }

            @GlassBox("exercised by the test") private <T extends Comparable<T>> T max(List<T> values) {
              T best = values.get(0);
              for (T value : values) { if (value.compareTo(best) > 0) { best = value; } }
              return best;
            }
            @GlassBox("exercised by the test") static int twice(int x) { return 2 * x; }
            @GlassBox("exercised by the test") public int already() { return 1; }

            int lambdaUser() { Supplier<Integer> s = () -> counter + untouched + 1; return s.get(); }
            Object anonymous() { return new Object() { @Override public String toString() { return "a"; } }; }
            Object local() { class Local {} return new Local(); }

            @GlassBox("exercised by the test") private static class Level1 {
              private static class Level2 {
                @GlassBox("exercised by the test") private static class Level3 {
                  @GlassBox("exercised by the test") private String deep() { return "deep"; }
                }
              }
            }

            @GlassBox("exercised by the test") private class Inner {}

            static class Sibling {
              Object ref() { return new Level1.Level2.Level3(); }
            }
          }
          """,
          "com/acme/Rate.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          record Rate(@GlassBox("exercised by the test") String code, int value) {}
          """,
          "com/acme/Color.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox(value = "exercised by the test", all = true)
          enum Color {
            RED { @Override String label() { return "r"; } },
            GREEN;

            private final int code;

            Color() { code = ordinal(); }

            private int code() { return code; }

            String label() { return name(); }
          }
          """,
          "com/acme/Shape.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox("exercised by the test")
          abstract sealed class Shape permits Circle, Square {}

          final class Circle extends Shape {}

          non-sealed class Square extends Shape {}
          """,
          "com/acme/Port.java",
          """
          package com.acme;

          interface Port {
            class Helper {}
          }
          """);

  static IntStream releases() {
    return Fixtures.releases();
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void opensEveryAnnotatedElementAndNothingElse(int release, @TempDir Path dir) {
    Path classes = Fixtures.compile(dir.resolve("main"), release, SOURCES);
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(report.hasErrors()).as(report.toJson()).isFalse();
    Bytecode calc = Bytecode.of(out, "com/acme/Calc");
    assertThat(isPublic(calc.access())).isTrue();
    assertThat(isPublic(calc.fieldAccess("counter"))).isTrue();
    assertThat(calc.fieldAccess("CONSTANT"))
        .isEqualTo(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL);
    assertThat(calc.fieldAccess("cache")).isEqualTo(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL);
    assertThat(calc.fieldAccess("total")).isEqualTo(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC);
    assertThat(isPrivate(calc.fieldAccess("untouched"))).isTrue();
    assertThat(isPublic(calc.methodAccess("<init>", "(I)V"))).isTrue();
    assertThat(isPackagePrivate(calc.methodAccess("<init>", "()V"))).isTrue();
    assertThat(calc.methodAccess("twice", "(I)I"))
        .isEqualTo(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC);
    assertThat(isPublic(calc.methodAccess("max", "(Ljava/util/List;)Ljava/lang/Comparable;")))
        .isTrue();
    assertThat(calc.method("max", "(Ljava/util/List;)Ljava/lang/Comparable;").signature)
        .isEqualTo(
            Bytecode.of(classes, "com/acme/Calc")
                .method("max", "(Ljava/util/List;)Ljava/lang/Comparable;")
                .signature);
    assertThat(calc.fieldAccess("cache"))
        .isNotEqualTo(Bytecode.of(classes, "com/acme/Calc").fieldAccess("cache"));
    assertThat(calc.field("cache").signature)
        .isEqualTo("Ljava/util/Map<Ljava/lang/String;Ljava/util/List<Ljava/lang/Integer;>;>;");
    assertThat(
            Bytecode.of(out, "com/acme/Calc")
                .method("lambda$lambdaUser$0", "()Ljava/lang/Integer;")
                .access)
        .isEqualTo(
            Bytecode.of(classes, "com/acme/Calc")
                .method("lambda$lambdaUser$0", "()Ljava/lang/Integer;")
                .access);

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(Tuple.tuple(RuleId.GB0102, "com.acme.Calc.already()"));
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void widensNestedTypesInEveryInnerClassesEntry(int release, @TempDir Path dir) {
    Path classes = Fixtures.compile(dir.resolve("main"), release, SOURCES);
    Path out = dir.resolve("out");

    GlassBoxTransformer.transform(classes, out, Options.defaults());

    String level1 = "com/acme/Calc$Level1";
    String level2 = "com/acme/Calc$Level1$Level2";
    String level3 = "com/acme/Calc$Level1$Level2$Level3";
    String inner = "com/acme/Calc$Inner";
    int entriesForLevel3 = 0;
    for (String owner :
        new String[] {"com/acme/Calc", level1, level2, level3, inner, "com/acme/Calc$Sibling"}) {
      Bytecode bytecode = Bytecode.of(out, owner);
      Bytecode original = Bytecode.of(classes, owner);
      bytecode
          .innerClassAccess(level1)
          .ifPresent(access -> assertThat(isPublic(access)).as(owner + " → Level1").isTrue());
      bytecode
          .innerClassAccess(level2)
          .ifPresent(access -> assertThat(isPrivate(access)).as(owner + " → Level2").isTrue());
      if (bytecode.innerClassAccess(level3).isPresent()) {
        entriesForLevel3++;
        assertThat(isPublic(bytecode.innerClassAccess(level3).get()))
            .as(owner + " → Level3")
            .isTrue();
        assertThat(bytecode.innerClassAccess(level3).get() & Opcodes.ACC_STATIC).isNotZero();
      }
      bytecode
          .innerClassAccess(inner)
          .ifPresent(access -> assertThat(isPublic(access)).as(owner + " → Inner").isTrue());
      assertThat(bytecode.nestHost()).isEqualTo(original.nestHost());
      assertThat(bytecode.nestMembers()).isEqualTo(original.nestMembers());
    }
    assertThat(entriesForLevel3)
        .as("Level3 is referenced from at least 3 class files")
        .isGreaterThanOrEqualTo(3);
    assertThat(isPublic(Bytecode.of(out, level1).access())).isTrue();
    assertThat(isPublic(Bytecode.of(out, level3).access())).isTrue();
    assertThat(isPackagePrivate(Bytecode.of(out, level2).access())).isTrue();
    assertThat(isPublic(Bytecode.of(out, level3).methodAccess("deep", "()Ljava/lang/String;")))
        .isTrue();
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void handlesRecordsEnumsAndSealedClasses(int release, @TempDir Path dir) {
    Path classes = Fixtures.compile(dir.resolve("main"), release, SOURCES);
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    Bytecode rate = Bytecode.of(out, "com/acme/Rate");
    assertThat(rate.fieldAccess("code")).isEqualTo(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL);
    assertThat(isPrivate(rate.fieldAccess("value"))).isTrue();
    assertThat(rate.methodAccess("code", "()Ljava/lang/String;")).isEqualTo(Opcodes.ACC_PUBLIC);
    assertThat(isPackagePrivate(rate.access())).isTrue();

    Bytecode color = Bytecode.of(out, "com/acme/Color");
    Bytecode originalColor = Bytecode.of(classes, "com/acme/Color");
    assertThat(isPublic(color.access())).isTrue();
    assertThat(color.fieldAccess("code")).isEqualTo(Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL);
    assertThat(isPublic(color.methodAccess("code", "()I"))).isTrue();
    assertThat(isPublic(color.methodAccess("label", "()Ljava/lang/String;"))).isTrue();
    assertThat(color.methodAccess("<init>", "(Ljava/lang/String;I)V"))
        .as("enum constructors are never opened")
        .isEqualTo(originalColor.methodAccess("<init>", "(Ljava/lang/String;I)V"));
    assertThat(color.fieldAccess("$VALUES")).isEqualTo(originalColor.fieldAccess("$VALUES"));

    Bytecode shape = Bytecode.of(out, "com/acme/Shape");
    assertThat(isPublic(shape.access())).isTrue();
    assertThat(shape.permittedSubclasses())
        .containsExactlyElementsOf(Bytecode.of(classes, "com/acme/Shape").permittedSubclasses());

    assertThat(report.diagnostics()).noneMatch(d -> d.element().startsWith("com.acme.Rate"));
    assertThat(report.diagnostics()).noneMatch(d -> d.element().startsWith("com.acme.Color"));
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void copiesUntouchedClassesByteForByte(int release, @TempDir Path dir) {
    Path classes = Fixtures.compile(dir.resolve("main"), release, SOURCES);
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    Map<String, byte[]> before = Fixtures.files(classes);
    Map<String, byte[]> after = Fixtures.files(out);
    assertThat(after.keySet()).isEqualTo(before.keySet());
    for (String untouched :
        new String[] {
          "com/acme/Calc$1.class",
          "com/acme/Calc$1Local.class",
          "com/acme/Color$1.class",
          "com/acme/Circle.class",
          "com/acme/Square.class",
          "com/acme/Port.class",
          "com/acme/Port$Helper.class"
        }) {
      assertThat(after.get(untouched)).as(untouched).isEqualTo(before.get(untouched));
    }
    assertThat(report.stats().classes()).isEqualTo(before.size());
    assertThat(report.stats().rewritten() + report.stats().copied()).isEqualTo(before.size());
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void isDeterministicAndProducesValidClassFiles(int release, @TempDir Path dir) throws Exception {
    Path classes = Fixtures.compile(dir.resolve("main"), release, SOURCES);
    Path first = dir.resolve("first");
    Path second = dir.resolve("second");

    Report a = GlassBoxTransformer.transform(classes, first, Options.defaults());
    Report b = GlassBoxTransformer.transform(classes, second, Options.defaults());

    Map<String, byte[]> firstFiles = Fixtures.files(first);
    Map<String, byte[]> secondFiles = Fixtures.files(second);
    assertThat(firstFiles.keySet()).isEqualTo(secondFiles.keySet());
    firstFiles.forEach(
        (name, bytes) -> assertThat(secondFiles.get(name)).as(name).isEqualTo(bytes));
    assertThat(a.toJson()).isEqualTo(b.toJson());

    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {first.toUri().toURL()}, getClass().getClassLoader())) {
      for (Map.Entry<String, byte[]> file : firstFiles.entrySet()) {
        StringWriter problems = new StringWriter();
        CheckClassAdapter.verify(
            new ClassReader(file.getValue()), loader, false, new PrintWriter(problems));
        assertThat(problems.toString()).as(file.getKey()).isEmpty();
        String className = file.getKey().replace('/', '.').replace(".class", "");
        assertThat(Class.forName(className, true, loader)).isNotNull();
      }
    }
  }
}
