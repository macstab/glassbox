/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.compiler.ReconcileContext;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Which units the participant parses while the user types: only those it can find a problem in. */
class GlassBoxParticipantTest {

  /** A reconcile of a working copy with a given source, which records whether its AST was asked. */
  private static final class Context extends ReconcileContext {
    private final ICompilationUnit unit;
    private boolean parsed;

    Context(String source) {
      super(null, null);
      unit =
          (ICompilationUnit)
              Proxy.newProxyInstance(
                  ICompilationUnit.class.getClassLoader(),
                  new Class<?>[] {ICompilationUnit.class},
                  (proxy, method, args) -> method.getName().equals("getSource") ? source : null);
    }

    @Override
    public ICompilationUnit getWorkingCopy() {
      return unit;
    }

    @Override
    public CompilationUnit getAST(int level) {
      parsed = true;
      return null;
    }
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      nullValues = "null",
      value = {
        "@GlassBox(\"why\") class Calc {}                       | true",
        "import com.macstab.glassbox.api.Conflict; class Calc {} | true",
        "class Calc {}                                          | false",
        "null                                                   | false"
      })
  void parsesAUnitOnlyIfItConcernsTheChecks(String source, boolean parsed) {
    Context context = new Context(source);

    new GlassBoxParticipant().reconcile(context);

    assertThat(context.parsed).isEqualTo(parsed);
  }
}
