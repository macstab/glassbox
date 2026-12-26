/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static com.macstab.glassbox.jdt.fixes.Fakes.fake;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The reflective access of a test unit that the rewrite replaces, as the IDEs list it. */
class ReflectionUsagesTest {

  private static final String CALC =
      """
      package com.acme;
      public class Calc {
        private int state;
        private int twice(int value) { return 2 * value; }
      }
      """;

  private static final String SPRING =
      """
      package org.springframework.test.util;
      public abstract class ReflectionTestUtils {
        public static void setField(Object target, String name, Object value) {}
        public static Object getField(Object target, String name) { return null; }
      }
      """;

  private static final String TEST = "test/com/acme/CalcTest.java";

  @TempDir Path dir;

  @Test
  void listsEveryRewritableCallOnceWithItsTarget() {
    Workspace workspace =
        workspace(
            """
            package com.acme;
            import java.lang.reflect.Field;
            import static org.springframework.test.util.ReflectionTestUtils.setField;
            class CalcTest {
              int test(Calc calc) throws Exception {
                setField(calc, "state", 3);
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                int read = field.getInt(calc);
                return read + (int) Calc.class.getDeclaredMethod("twice", int.class).invoke(calc, 1);
              }
            }
            """);
    String source = workspace.source(TEST);

    List<ReflectionUsages.Usage> usages =
        ReflectionUsages.in(workspace.unit(TEST), source, workspace);

    // The JDK pattern once, at the lookup: setAccessible and getInt belong to it.
    assertThat(usages)
        .extracting(usage -> source.substring(usage.offset(), usage.offset() + usage.length()))
        .containsExactly(
            "setField(calc, \"state\", 3)",
            "Calc.class.getDeclaredField(\"state\")",
            "Calc.class.getDeclaredMethod(\"twice\", int.class).invoke(calc, 1)");
    assertThat(usages)
        .extracting(ReflectionUsages.Usage::message)
        .containsExactly(
            "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the compiler checks",
            "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the compiler checks",
            "Reflective access to 'Calc.twice()'; GlassBox turns it into plain Java that the compiler checks");
  }

  @Test
  void theResolutionIsNamedFromTheMarkerMessageWithoutComputingTheRewrite() {
    Workspace workspace =
        workspace(
            """
            package com.acme;
            class CalcTest {
              int test(Calc calc) throws Exception {
                return (int) Calc.class.getDeclaredField("state").getInt(calc);
              }
            }
            """);
    String source = workspace.source(TEST);
    ReflectionUsages.Usage usage =
        ReflectionUsages.in(workspace.unit(TEST), source, workspace).get(0);

    String label = ReflectionUsages.label(usage.message());

    assertThat(label).isEqualTo("Replace reflection with direct access to 'Calc.state' (GlassBox)");
    assertThat(GlassBoxFixes.forReflection(workspace.unit(TEST), source, usage.offset(), workspace))
        .extracting(GlassBoxFixes.Fix::label)
        .containsExactly(label);
    assertThat(ReflectionUsages.label("something else")).isNull();
    assertThat(ReflectionUsages.label("Reflective access to 'Calc.state'")).isNull();
  }

  @Test
  void aLookupOnAClassVariableIsListedLikeOneOnTheClassLiteral() {
    Workspace workspace =
        workspace(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void test(Calc calc) throws Exception {
                Class<Calc> type = Calc.class;
                var inferred = Calc.class;
                Field first = type.getDeclaredField("state");
                Field second = inferred.getDeclaredField("state");
                first.setInt(calc, 1);
                second.setInt(calc, 2);
              }
            }
            """);
    String source = workspace.source(TEST);

    assertThat(ReflectionUsages.in(workspace.unit(TEST), source, workspace))
        .extracting(usage -> source.substring(usage.offset(), usage.offset() + usage.length()))
        .containsExactly(
            "type.getDeclaredField(\"state\")", "inferred.getDeclaredField(\"state\")");
  }

  @Test
  void eachUsageIsWhereTheFixApplies() {
    Workspace workspace =
        workspace(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void test(Calc calc) {
                ReflectionTestUtils.setField(calc, "state", 3);
              }
            }
            """);

    ReflectionUsages.Usage usage =
        ReflectionUsages.in(workspace.unit(TEST), workspace.source(TEST), workspace).get(0);

    assertThat(
            GlassBoxFixes.forReflection(
                workspace.unit(TEST), workspace.source(TEST), usage.offset(), workspace))
        .extracting(GlassBoxFixes.Fix::label)
        .containsExactly("Replace reflection with direct access to 'Calc.state' (GlassBox)");
  }

  @Test
  void reflectionTheRewriteCannotReplaceIsNotListed() {
    Workspace workspace =
        workspace(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void test(Calc calc, String name) throws Exception {
                ReflectionTestUtils.setField(calc, name, 3);
                ReflectionTestUtils.setField(calc, "missing", 3);
                Calc.class.getDeclaredFields();
              }
            }
            """);

    assertThat(ReflectionUsages.in(workspace.unit(TEST), workspace.source(TEST), workspace))
        .isEmpty();
  }

  @Test
  void handlesHeldByAFieldOrAParameterAndOtherLocalsAreNotListed() {
    Workspace workspace =
        workspace(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              Field held;
              void test(Calc calc, Field given) throws Exception {
                held.set(calc, 1);
                given.set(calc, 2);
                String text = "";
                text.length();
              }
            }
            """);

    assertThat(ReflectionUsages.in(workspace.unit(TEST), workspace.source(TEST), workspace))
        .isEmpty();
  }

  @Test
  void theTestUnitsAreTheTestCodeOfTheProjectsOwnSourceFolders() throws Exception {
    IClasspathEntry testEntry = fake(IClasspathEntry.class, "isTest", true);
    IPackageFragmentRoot testRoot =
        fake(IPackageFragmentRoot.class, "getResolvedClasspathEntry", testEntry);
    ICompilationUnit testUnit = fake(ICompilationUnit.class, "getAncestor", testRoot);
    ICompilationUnit mainUnit = fake(ICompilationUnit.class);
    IPackageFragment fragment =
        fake(
            IPackageFragment.class,
            "getCompilationUnits",
            new ICompilationUnit[] {testUnit, mainUnit});
    IPackageFragmentRoot source =
        root(
            IPackageFragmentRoot.K_SOURCE,
            IClasspathEntry.CPE_SOURCE,
            new IJavaElement[] {fake(IJavaElement.class), fragment});
    // A library jar, and the source folder of another project the classpath names.
    IPackageFragmentRoot binary =
        root(IPackageFragmentRoot.K_BINARY, IClasspathEntry.CPE_LIBRARY, null);
    IPackageFragmentRoot foreign =
        root(
            IPackageFragmentRoot.K_SOURCE,
            IClasspathEntry.CPE_PROJECT,
            new IJavaElement[] {fragment});
    IJavaProject project =
        fake(
            IJavaProject.class,
            "getPackageFragmentRoots",
            new IPackageFragmentRoot[] {binary, foreign, source});

    assertThat(ReflectionUsages.testUnits(project)).containsExactly(testUnit);
  }

  private static IPackageFragmentRoot root(int kind, int entryKind, IJavaElement[] children) {
    return fake(
        IPackageFragmentRoot.class,
        "getKind",
        kind,
        "getRawClasspathEntry",
        fake(IClasspathEntry.class, "getEntryKind", entryKind),
        "getChildren",
        children);
  }

  @Test
  void aSourceWithoutAnyRecognizedNameNeedsNoParse() {
    assertThat(ReflectionUsages.mayContain("class A { int x = calc.state; }")).isFalse();
    assertThat(ReflectionUsages.mayContain("import static x.ReflectionTestUtils.*;")).isTrue();
    assertThat(ReflectionUsages.mayContain("Class.forName(\"com.acme.Calc$Rate\")")).isTrue();
    assertThat(ReflectionUsages.mayContain("type.getConstructor()")).isTrue();
    assertThat(ReflectionUsages.mayContain("Whitebox.getInternalState(a, \"b\")")).isTrue();
  }

  @Test
  void aClassLookedUpByNameIntoALocalIsListedOnce() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                "package com.acme; public class Calc { private enum Mode { FAST, SAFE } }")
            .test(
                "com/acme/CalcTest.java",
                """
                package com.acme;
                class CalcTest {
                  Object[] test() throws Exception {
                    Class<?> mode = Class.forName("com.acme.Calc$Mode");
                    return mode.getEnumConstants();
                  }
                }
                """)
            .parse();
    String source = workspace.source(TEST);

    // One rewrite (every use of the local together), so one place in the list.
    assertThat(ReflectionUsages.in(workspace.unit(TEST), source, workspace)).hasSize(1);
  }

  private Workspace workspace(String test) {
    return new Workspace(dir)
        .main("com/acme/Calc.java", CALC)
        .test("org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .test("com/acme/CalcTest.java", test)
        .parse();
  }
}
