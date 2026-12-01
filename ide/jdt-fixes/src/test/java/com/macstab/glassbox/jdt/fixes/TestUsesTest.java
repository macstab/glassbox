/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.LinkedHashMap;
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
  }
}
