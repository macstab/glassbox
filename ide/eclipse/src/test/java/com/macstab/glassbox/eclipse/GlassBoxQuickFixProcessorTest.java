/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static com.macstab.glassbox.eclipse.Fakes.fake;
import static com.macstab.glassbox.eclipse.Fakes.unexpected;
import static org.assertj.core.api.Assertions.assertThat;

import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.compiler.IProblem;
import org.junit.jupiter.api.Test;

/** The quick fix handles the "not visible" problems only. */
class GlassBoxQuickFixProcessorTest {

  @Test
  void aProblemThatIsNoAccessErrorHasNoCorrectionWithoutLookingAtTheUnit() {
    ICompilationUnit unit = fake(ICompilationUnit.class, (method, args) -> unexpected(method));

    assertThat(new GlassBoxQuickFixProcessor().hasCorrections(unit, IProblem.UndefinedField))
        .isFalse();
    assertThat(GlassBoxQuickFixProcessor.NOT_VISIBLE).doesNotContain(IProblem.UndefinedField);
  }
}
