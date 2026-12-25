/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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

  @Test
  void aSupertypeOfANewerClassFileVersionThanAsmReadsIsUnresolvedAndWarnedOnce(@TempDir Path dir)
      throws Exception {
    Path lib =
        Fixtures.compile(
            dir.resolve("lib"),
            17,
            Map.of("com/lib/Base.java", "package com.lib; public class Base {}"));
    Path main =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Port.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox("exercised by the test")
                interface Port {
                  default int send(int value) { return twice(value); }
                  @GlassBox("exercised by the test") private int twice(int value) { return 2 * value; }
                }
                """,
                "com/acme/Adapter.java",
                "package com.acme; class Adapter extends com.lib.Base implements Port {}"),
            lib);
    Path base = lib.resolve("com/lib/Base.class");
    byte[] bytes = Files.readAllBytes(base);
    bytes[6] = 0;
    bytes[7] = 74;
    Files.write(base, bytes);

    Report report =
        GlassBoxTransformer.transform(
            main, dir.resolve("out"), Options.defaults().withClasspath(List.of(lib)));

    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0306);
          assertThat(d.element()).isEqualTo("com.lib.Base");
        });
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void failsWhenASubclassWouldOverrideTheOpenedMethod(int release, @TempDir Path dir)
      throws Exception {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/A.java",
                caller("@GlassBox(\"exercised by the test\")"),
                "com/acme/B.java",
                SUBCLASS));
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
  void aForbiddenAcceptStillReportsTheOverrideWhenItsRuleIsLowered(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/A.java",
                caller("@GlassBox(value = \"verified\", accept = GlassBox.OVERRIDE)"),
                "com/acme/B.java",
                SUBCLASS));
    Options lowered =
        Options.defaults()
            .withPolicy(
                Policy.builder()
                    .allowAccept(false)
                    .severity(RuleId.GB0104, Severity.WARN)
                    .severity(RuleId.GB0301, Severity.WARN)
                    .build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), lowered);

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule)
        .containsExactlyInAnyOrder(RuleId.GB0104, RuleId.GB0301);
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void callsKeepWorkingWithoutASubclass(int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of("com/acme/A.java", caller("@GlassBox(\"exercised by the test\")")));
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
                  @GlassBox("exercised by the test") String m() { return "P"; }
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
                public class Base { @GlassBox("exercised by the test") private String name() { return "base"; } }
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
  void acceptedOverrideSilencesTheDefaultMethodConflictEvenForAFinalMethod(
      int release, @TempDir Path dir) {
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
                public class Base {
                  @GlassBox(value = "verified", accept = GlassBox.OVERRIDE)
                  private final String name() { return "base"; }
                }
                """,
                "com/acme/Child.java",
                "package com.acme; public class Child extends Base implements Named {}"));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    // The final method is still a GB0305 candidate, but Child never declares name() itself, so
    // the JVM load never fails; accept = OVERRIDE silences the GB0301 dispatch warning as usual.
    assertThat(report.diagnostics()).isEmpty();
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
                  @GlassBox("exercised by the test") private Comparator<Object> reversed() { return null; }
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
                  @GlassBox("exercised by the test") private String hidden() { return "b"; }
                  @GlassBox("exercised by the test") private String uncalled() { return "u"; }
                  @GlassBox("exercised by the test") private static String util() { return "s"; }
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

  @Test
  void anOpenedProtectedMethodIsOverriddenBeforeAndAfterSoDispatchDoesNotChange(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/Base.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class Base {
                  @GlassBox("exercised by the test") protected String shared() { return "b"; }
                  public static String run(Base target) { return target.shared(); }
                }
                """,
                "com/acme/sub/Child.java",
                """
                package com.acme.sub;
                public class Child extends com.acme.Base {
                  @Override public String shared() { return "c"; }
                  public static String runChild() { return run(new Child()); }
                }
                """));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    assertThat(report.diagnostics()).isEmpty();
    assertThat(report.widenings()).hasSize(1);
    assertThat(Fixtures.call("com.acme.sub.Child", "runChild", out)).isEqualTo("c");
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
                  @GlassBox("exercised by the test") private String m() { return "A"; }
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
                  @GlassBox("exercised by the test") private String m() { return "A"; }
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
                  @GlassBox("exercised by the test") private String m() { return "j"; }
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
                  @com.macstab.glassbox.GlassBox("exercised by the test") private String m() { return "A.m"; }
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
            Map.of(
                "com/acme/A.java",
                caller("@GlassBox(\"exercised by the test\")"),
                "com/acme/B.java",
                SUBCLASS));
    Options warn =
        Options.defaults()
            .withPolicy(Policy.builder().severity(RuleId.GB0301, Severity.WARN).build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), warn);

    assertThat(report.hasErrors()).isFalse();
    assertThat(report.diagnostics(Severity.WARN)).hasSize(1);
    assertThat(Fixtures.call("com.acme.B", "runB", dir.resolve("out")))
        .isEqualTo("B.m,B.m,B.m,B.m");
  }

  private static final String FINAL_OWNER =
      """
      package com.acme;

      import com.macstab.glassbox.GlassBox;

      public class A {
        @GlassBox("exercised by the test") %s String m() { return "A.m"; }
      }
      """;

  /** No call site of m() anywhere: the final check must not depend on calls. */
  private static final String FINAL_OVERRIDER =
      """
      package %s;

      public class B extends com.acme.A {
        %s String m() { return "B.m"; }
        public static String load() { return "loaded"; }
      }
      """;

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void failsWhenASubclassWouldOverrideAnOpenedFinalMethodWithoutAnyCalls(
      int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/A.java", FINAL_OWNER.formatted("private final"),
                "com/acme/B.java", FINAL_OVERRIDER.formatted("com.acme", "public")));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertFinalOverrideReported(report, "com.acme.B");

    // Why it is an error: lowered to a warning, the opened A makes B unloadable.
    Options warn =
        Options.defaults()
            .withPolicy(Policy.builder().severity(RuleId.GB0305, Severity.WARN).build());
    Path out = dir.resolve("warned");
    GlassBoxTransformer.transform(classes, out, warn);
    assertThatThrownBy(() -> Fixtures.call("com.acme.B", "load", out))
        // HotSpot: IncompatibleClassChangeError "overrides final method"; OpenJ9: VerifyError
        // "final method overridden".
        .isInstanceOf(LinkageError.class)
        .hasMessageContaining("final method");
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void acceptOverrideDoesNotSilenceAnOpenedFinalMethodOverride(int release, @TempDir Path dir) {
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
                  @GlassBox(value = "verified", accept = GlassBox.OVERRIDE)
                  private final String m() { return "A.m"; }
                }
                """,
                "com/acme/B.java",
                FINAL_OVERRIDER.formatted("com.acme", "public")));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertFinalOverrideReported(report, "com.acme.B");
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void failsWhenASubclassInAnotherPackageWouldOverrideAnOpenedPackagePrivateFinalMethod(
      int release, @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            release,
            Map.of(
                "com/acme/A.java", FINAL_OWNER.formatted("final"),
                "com/acme/sub/B.java", FINAL_OVERRIDER.formatted("com.acme.sub", "public")));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertFinalOverrideReported(report, "com.acme.sub.B");
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void privateOrStaticSubclassMethodsCannotOverrideAnOpenedFinalMethod(
      int release, @TempDir Path dir) {
    for (String modifiers : new String[] {"private", "public static"}) {
      Path base = dir.resolve(modifiers.replace(' ', '-'));
      Path classes =
          Fixtures.compile(
              base.resolve("main"),
              release,
              Map.of(
                  "com/acme/A.java", FINAL_OWNER.formatted("private final"),
                  "com/acme/B.java", FINAL_OVERRIDER.formatted("com.acme", modifiers)));
      Path out = base.resolve("out");

      Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

      assertThat(report.diagnostics()).as(modifiers).isEmpty();
      assertThat(Fixtures.call("com.acme.B", "load", out)).as(modifiers).isEqualTo("loaded");
    }
  }

  @Test
  void classFilesBeforeJava11StillFailOnAnOverriddenFinalMethod(@TempDir Path dir) {
    Fixtures.Result result =
        Fixtures.tryCompile(
            dir.resolve("main"),
            8,
            Map.of(
                "com/acme/A.java", FINAL_OWNER.formatted("private final"),
                "com/acme/B.java", FINAL_OVERRIDER.formatted("com.acme", "public")));
    assumeTrue(result.success(), "javac of this JDK no longer supports --release 8");

    Report report =
        GlassBoxTransformer.transform(result.classes(), dir.resolve("out"), Options.defaults());

    assertFinalOverrideReported(report, "com.acme.B");
  }

  @Test
  void reportsCallsThroughTheSuperclassMethodTheOpenedMethodOverrides(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/S.java",
                """
                package com.acme;
                public class S {
                  String m() { return "S.m"; }
                  public static String run(S target) { return target.m(); }
                }
                """,
                "com/acme/A.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class A extends S {
                  @GlassBox("exercised by the test") String m() { return "A.m"; }
                }
                """,
                "com/other/C.java",
                """
                package com.other;
                public class C extends com.acme.A {
                  public String m() { return "C.m"; }
                  public static String runC() { return com.acme.S.run(new C()); }
                }
                """));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    // Opening changes which method the existing call S.run -> target.m() selects for a C.
    String before = (String) Fixtures.call("com.other.C", "runC", classes);
    if (!report.hasErrors()) {
      String after = (String) Fixtures.call("com.other.C", "runC", out);
      assertThat(after).as("dispatch in the opened copy").isEqualTo(before);
    }
    assertThat(report.diagnostics()).extracting(Diagnostic::rule).contains(RuleId.GB0301);
  }

  @Test
  void reportsCallsThroughASuperclassMethodThatIsOpenedAlongside(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/base/T.java",
                """
                package com.base;
                import com.macstab.glassbox.GlassBox;
                public class T {
                  @GlassBox("exercised by the test") String m() { return "T.m"; }
                  public static String run(T target) { return target.m(); }
                }
                """,
                "com/acme/A.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class A extends com.base.T {
                  @GlassBox("exercised by the test") String m() { return "A.m"; }
                }
                """,
                "com/other/C.java",
                """
                package com.other;
                public class C extends com.acme.A { public String m() { return "C.m"; } }
                """));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    // Both opened, A.m overrides T.m, so the call T.run -> target.m() reaches A.m or C.m.
    assertThat(report.diagnostics())
        .filteredOn(d -> d.rule() == RuleId.GB0301)
        .extracting(Diagnostic::element)
        .contains("com.acme.A.m()");
  }

  @Test
  void ignoresCallsThroughASuperclassMethodTheOpenedMethodDoesNotOverride(@TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/base/T.java",
                """
                package com.base;
                public class T {
                  String m() { return "T.m"; }
                  public static String run(T target) { return target.m(); }
                }
                """,
                "com/mid/Q.java",
                """
                package com.mid;
                public class Q extends com.base.T { static String m() { return "Q.m"; } }
                """,
                "com/acme/P.java",
                """
                package com.acme;
                public class P extends com.mid.Q { private String m() { return "P.m"; } }
                """,
                "com/acme/A.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class A extends P {
                  @GlassBox("exercised by the test") String m() { return "A.m"; }
                }
                """,
                "com/acme/U.java",
                """
                package com.acme;
                public class U {
                  String m() { return "U.m"; }
                  static String run(U target) { return target.m(); }
                }
                """,
                "com/other/C.java",
                """
                package com.other;
                public class C extends com.acme.A {
                  public String m() { return "C.m"; }
                  public static String runC() { return com.base.T.run(new C()); }
                }
                """));
    Path out = dir.resolve("out");

    Report report = GlassBoxTransformer.transform(classes, out, Options.defaults());

    // T.m is package-private in another package: neither A.m nor C.m overrides it, before or after.
    assertThat(report.diagnostics()).isEmpty();
    assertThat(Fixtures.call("com.other.C", "runC", out)).isEqualTo("T.m");
  }

  @Test
  void stillReportsCallsThroughTheOpenedClassWhenASuperclassIsNotOnTheClasspath(@TempDir Path dir) {
    Path lib =
        Fixtures.compile(
            dir.resolve("lib"),
            17,
            Map.of("com/lib/Base.java", "package com.lib; public class Base {}"));
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/A.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class A extends com.lib.Base {
                  @GlassBox("exercised by the test") String m() { return "A.m"; }
                  public static String run(A target) { return target.m(); }
                }
                """,
                "com/other/C.java",
                """
                package com.other;
                public class C extends com.acme.A { public String m() { return "C.m"; } }
                """),
            lib);

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0301);
  }

  @Test
  void aSubclassThatAlreadyOverridesThroughAPublicMethodInTheOwnersPackageIsNotReported(
      @TempDir Path dir) {
    Path classes = compileChain(dir, "public String m()", "public String m()");

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics()).isEmpty();
    assertThat(Fixtures.call("com.other.Q", "runQ", classes)).isEqualTo("Q");
    assertThat(Fixtures.call("com.other.Q", "runQ", dir.resolve("out"))).isEqualTo("Q");
  }

  @Test
  void aSubclassIsStillReportedWhenTheIntermediateMethodDoesNotOverrideBeforeOpening(
      @TempDir Path dir) {
    Path classes = compileChain(dir, "String m()", "public String m()");

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0301);
  }

  @Test
  void aSubclassIsStillReportedWhenTheIntermediateClassDeclaresNoMethod(@TempDir Path dir) {
    Path classes = compileChain(dir, null, "public String m()");

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0301);
  }

  @Test
  void aSubclassIsStillReportedWhenTheIntermediateClassLiesOutsideTheOwnersPackage(
      @TempDir Path dir) {
    Path classes =
        Fixtures.compile(
            dir.resolve("main"),
            17,
            Map.of(
                "com/acme/P.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class P {
                  @GlassBox("exercised by the test") String m() { return "P"; }
                  public String call() { return m(); }
                }
                """,
                "com/mid/Mid.java",
                "package com.mid; public class Mid extends com.acme.P { public String m() { return \"Mid\"; } }",
                "com/other/Q.java",
                "package com.other; public class Q extends com.mid.Mid { public String m() { return \"Q\"; } }"));

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics()).extracting(Diagnostic::rule).containsOnly(RuleId.GB0301);
  }

  /** P (opened, com.acme) <- Mid (com.acme) <- Q (com.other); {@code null} omits Mid's method. */
  private static Path compileChain(Path dir, String midMethod, String subMethod) {
    String mid = midMethod == null ? "" : midMethod + " { return \"Mid\"; }";
    return Fixtures.compile(
        dir.resolve("main"),
        17,
        Map.of(
            "com/acme/P.java",
            """
            package com.acme;
            import com.macstab.glassbox.GlassBox;
            public class P {
              @GlassBox("exercised by the test") String m() { return "P"; }
              public String call() { return m(); }
              public static String run(P p) { return p.call(); }
            }
            """,
            "com/acme/Mid.java",
            "package com.acme; public class Mid extends P { " + mid + " }",
            "com/other/Q.java",
            "package com.other; public class Q extends com.acme.Mid { "
                + subMethod
                + " { return \"Q\"; } public static String runQ() { return com.acme.P.run(new Q()); } }"));
  }

  private static void assertFinalOverrideReported(Report report, String subclass) {
    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics())
        .singleElement()
        .satisfies(d -> {
          assertThat(d.rule()).isEqualTo(RuleId.GB0305);
          assertThat(d.element()).isEqualTo("com.acme.A.m()");
          assertThat(d.message())
              .contains(subclass, "override the opened final method")
              .doesNotContain("accept");
        });
  }

  private static String caller(String annotation) {
    return CALLER.formatted("").replace("private String m()", annotation + " private String m()");
  }
}
