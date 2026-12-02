/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/** Opening a method must never silently change which method runs. */
class DispatchAnalysisTest {

  private static final String CALLER =
      """
      package com.acme;

      import com.macstab.glassbox.GlassBox;
      import java.util.function.Supplier;

      public class A {
        %s
        private String m() { return "A.m"; }
        public String callSelf() { return m(); }
        public String callOther(A other) { return other.m(); }
        public String callNest() { return new Inner().go(); }
        public String callReference() { Supplier<String> s = this::m; return s.get(); }
        class Inner { String go() { return m(); } }

        public static String runWith(A target) {
          return target.callSelf() + "," + target.callOther(target) + ","
              + target.callNest() + "," + target.callReference();
        }
        public static String runA() { return runWith(new A()); }
      }
      """;

  private static final String SUBCLASS =
      """
      package com.acme;

      public class B extends A {
        public String m() { return "B.m"; }
        public static String runB() { return runWith(new B()); }
      }
      """;

  static IntStream releases() {
    return Fixtures.releases();
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void failsWhenASubclassWouldOverrideTheOpenedMethod(int release, @TempDir Path dir)
      throws Exception {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of("com/acme/A.java", caller("@GlassBox"), "com/acme/B.java", SUBCLASS));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0301);
          assertThat(d.element()).isEqualTo("com.acme.A.m()");
          assertThat(d.message()).contains("com.acme.B declares the same method");
        });
    try (var files = Files.list(out)) {
      assertThat(files).as("no output on errors").isEmpty();
    }
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void acceptedOverrideReallyChangesDispatch(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/A.java",
                caller("@GlassBox(value = \"verified\", accept = GlassBox.OVERRIDE)"),
                "com/acme/B.java",
                SUBCLASS));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(report.hasErrors()).isFalse();
    assertThat(Fixtures.call("com.acme.B", "runB", classes)).isEqualTo("A.m,A.m,A.m,A.m");
    assertThat(Fixtures.call("com.acme.B", "runB", out)).isEqualTo("B.m,B.m,B.m,B.m");
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void callsKeepWorkingWithoutASubclass(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"), release, Map.of("com/acme/A.java", caller("@GlassBox")));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(report.hasErrors()).isFalse();
    assertThat(Fixtures.call("com.acme.A", "runA", out)).isEqualTo("A.m,A.m,A.m,A.m");
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void detectsCrossPackageOverrideOfAPackagePrivateMethod(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/P.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class P {
                  @GlassBox String m() { return "P"; }
                  public String call() { return m(); }
                }
                """,
                "com/acme/SamePackage.java",
                """
                package com.acme;
                class SamePackage extends P { String m() { return "S"; } }
                """,
                "com/other/Q.java",
                """
                package com.other;
                public class Q extends com.acme.P { public String m() { return "Q"; } }
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0301);
          assertThat(d.message()).contains("com.other.Q").doesNotContain("SamePackage");
        });
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void detectsAnOpenedMethodWinningOverADefaultMethod(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/Named.java",
                "package com.acme; public interface Named { default String name() { return \"default\"; } }",
                "com/acme/Base.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class Base { @GlassBox private String name() { return "base"; } }
                """,
                "com/acme/Child.java",
                "package com.acme; public class Child extends Base implements Named {}"));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0301);
          assertThat(d.message())
              .contains("com.acme.Child inherits the default method com.acme.Named.name()");
        });
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void detectsDefaultMethodsOfJdkInterfaces(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/Base.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                import java.util.Comparator;
                public class Base {
                  @GlassBox private Comparator<Object> reversed() { return null; }
                }
                """,
                "com/acme/Child.java",
                """
                package com.acme;
                public abstract class Child extends Base implements java.util.Comparator<Object> {}
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .extracting(Diagnostic::message)
        .singleElement()
        .asString()
        .contains("java.util.Comparator.reversed()");
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void reportsNoConflictWhenDispatchCannotChange(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/Base.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class Base {
                  @GlassBox private String hidden() { return "b"; }
                  @GlassBox private String uncalled() { return "u"; }
                  @GlassBox private static String util() { return "s"; }
                  public String call() { return hidden() + util(); }
                }
                """,
                "com/acme/Child.java",
                """
                package com.acme;
                public class Child extends Base {
                  private String hidden() { return "c"; }
                  public String uncalled() { return "c"; }
                  public static String util() { return "c"; }
                }
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics()).isEmpty();
    assertThat(report.widenings()).hasSize(3);
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void aPrivateIntermediateOverrideDoesNotHideADefaultMethodFurtherDown(
      int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/A.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class A {
                  @GlassBox private String m() { return "A"; }
                  public String call() { return m(); }
                }
                """,
                "com/acme/B.java",
                "package com.acme; public class B extends A { private String m() { return \"B\"; } }",
                "com/acme/I.java",
                "package com.acme; public interface I { default String m() { return \"I\"; } }",
                "com/acme/C.java",
                "package com.acme; public class C extends B implements I {}"));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0301);
          assertThat(d.message()).contains("com.acme.C inherits the default method com.acme.I.m()");
        });
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void aNonPrivateIntermediateOverrideHidesTheDefaultMethodSoNoConflictIsReported(
      int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/A.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class A {
                  @GlassBox private String m() { return "A"; }
                  public String call() { return m(); }
                }
                """,
                "com/acme/B.java",
                "package com.acme; public class B extends A { public String m() { return \"B\"; } }",
                "com/acme/I.java",
                "package com.acme; public interface I { default String m() { return \"I\"; } }",
                "com/acme/C.java",
                "package com.acme; public class C extends B implements I {}"));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    // B already publicly overriding A.m() is its own conflict; C inheriting B's override already
    // hides I's default method, so opening A.m() raises no second, redundant conflict for C.
    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0301);
          assertThat(d.message()).contains("com.acme.B declares the same method");
        });
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void detectsAnInheritedOverrideOfAnOpenedInterfaceDefaultMethod(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/J.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public interface J {
                  @GlassBox private String m() { return "j"; }
                }
                """,
                "com/acme/Base.java",
                "package com.acme; public class Base { public String m() { return \"base\"; } }",
                "com/acme/Impl.java",
                "package com.acme; public class Impl extends Base implements J {}"));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0301);
          assertThat(d.message()).contains("com.acme.Impl inherits from com.acme.Base");
        });
  }

  @Test
  void classFilesBeforeJava11UseInvokespecialAndDoNotChangeDispatch(@TempDir Path dir) {
    Fixtures.Result result =
        Fixtures.tryCompile(
            dir.resolve("main"),
            8,
            Map.of(
                "com/acme/A.java",
                """
                package com.acme;
                public class A {
                  @com.macstab.glassbox.GlassBox private String m() { return "A.m"; }
                  public String callSelf() { return m(); }
                }
                """,
                "com/acme/B.java",
                "package com.acme; public class B extends A { public String m() { return \"B.m\"; } }"));
    assumeTrue(result.success(), "javac of this JDK no longer supports --release 8");
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(result.classes(), out, Options.defaults());

    assertThat(report.diagnostics()).isEmpty();
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void severityCanBeLoweredToWarning(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of("com/acme/A.java", caller("@GlassBox"), "com/acme/B.java", SUBCLASS));
    Options warn =
        Options.defaults()
            .withPolicy(Policy.builder().severity(RuleId.GB0301, Severity.WARN).build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), warn);

    assertThat(report.hasErrors()).isFalse();
    assertThat(report.diagnostics(Severity.WARN)).hasSize(1);
    assertThat(Fixtures.call("com.acme.B", "runB", dir.resolve("out")))
        .isEqualTo("B.m,B.m,B.m,B.m");
  }

  private static String caller(String annotation) {
    return CALLER.formatted("").replace("private String m()", annotation + " private String m()");
  }
}
