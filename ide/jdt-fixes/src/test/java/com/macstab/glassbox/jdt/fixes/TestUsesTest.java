/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TestUsesTest {

  @TempDir Path dir;

  @Test
  void theLabelCountsTheUsesLikeTheVsCodeLens() {
    String message = "Opened for tests by @GlassBox";
    assertThat(TestUses.label(message, 0))
        .isEqualTo("Opened for tests by @GlassBox · 0 uses in tests");
    assertThat(TestUses.label(message, 1))
        .isEqualTo("Opened for tests by @GlassBox · 1 use in tests");
    assertThat(TestUses.label(message, 3))
        .isEqualTo("Opened for tests by @GlassBox · 3 uses in tests");
  }

  @Test
  void countsTheUsesOfEveryOpenedMemberInAParsedTestClass() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class Calc {
                  @GlassBox private int state;
                  @GlassBox private int step() { return state; }
                  @GlassBox private Calc(int state) { this.state = state; }
                  @GlassBox private int unused;
                  public Calc() {}
                }
                """)
            .test(
                "com/acme/other/CalcTest.java",
                """
                package com.acme.other;
                import com.acme.Calc;
                class CalcTest {
                  int use(Calc calc) {
                    calc.state = 1;
                    return calc.state + calc.step() + new Calc(2).step();
                  }
                }
                """)
            .parse();
    CompilationUnit calc = workspace.unit("main/com/acme/Calc.java");
    Map<String, String> keys = new LinkedHashMap<>();
    for (DeclarationChecks.Opened opened : DeclarationChecks.opened(calc)) {
      String name =
          workspace
              .source("main/com/acme/Calc.java")
              .substring(opened.start(), opened.start() + opened.length());
      keys.put(TestUses.keyAt(calc, opened.start()), name);
    }

    Map<String, Integer> uses =
        TestUses.count(
            workspace.unit("test/com/acme/other/CalcTest.java"), Set.copyOf(keys.keySet()));

    Map<String, Integer> byName = new LinkedHashMap<>();
    uses.forEach((key, count) -> byName.put(keys.get(key), count));
    assertThat(keys.values()).containsExactlyInAnyOrder("state", "step", "Calc", "unused");
    assertThat(byName)
        .containsOnly(Map.entry("state", 2), Map.entry("step", 2), Map.entry("Calc", 1));
    assertThat(TestUses.countAll(workspace.unit("test/com/acme/other/CalcTest.java")))
        .containsAllEntriesOf(uses);
  }

  @Test
  void aQualifiedConstructorCallDoesNotAlsoCountAsAUseOfItsEnclosingType() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class Calc {
                  @GlassBox
                  private static class Rate {
                    @GlassBox private Rate() {}
                  }
                }
                """)
            .test(
                "com/acme/other/CalcTest.java",
                """
                package com.acme.other;
                class CalcTest {
                  Object rate() { return new com.acme.Calc.Rate(); }
                }
                """)
            .parse();
    CompilationUnit calc = workspace.unit("main/com/acme/Calc.java");
    // In source order: the class Rate first, then its constructor.
    List<DeclarationChecks.Opened> marks = DeclarationChecks.opened(calc);
    String classKey = TestUses.keyAt(calc, marks.get(0).start());
    String constructorKey = TestUses.keyAt(calc, marks.get(1).start());

    Map<String, Integer> uses =
        TestUses.count(
            workspace.unit("test/com/acme/other/CalcTest.java"), Set.of(classKey, constructorKey));

    // new com.acme.Calc.Rate() names Rate only to select the constructor; it is not a use of the
    // type Rate on its own, or the class's own count would be inflated by every call.
    assertThat(uses).containsOnly(Map.entry(constructorKey, 1));
  }

  @Test
  void aNameInAnImportDeclarationIsNotCountedAsAUse() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Hidden.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox
                public class Hidden {}
                """)
            .test(
                "com/acme/other/HiddenTest.java",
                """
                package com.acme.other;
                import com.acme.Hidden;
                class HiddenTest {
                  int use(Hidden h) { return 1; }
                }
                """)
            .parse();
    CompilationUnit main = workspace.unit("main/com/acme/Hidden.java");
    String hiddenKey = TestUses.keyAt(main, DeclarationChecks.opened(main).get(0).start());

    Map<String, Integer> uses =
        TestUses.count(workspace.unit("test/com/acme/other/HiddenTest.java"), Set.of(hiddenKey));

    // Only the variable declaration's type is a real use; the import's own name is not.
    assertThat(uses).containsOnly(Map.entry(hiddenKey, 1));
  }
}
