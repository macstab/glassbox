/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.text.edits.InsertEdit;
import org.junit.jupiter.api.Test;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;

/** A fix that changes a unit which is no file of the workspace is not offered. */
class ProposalsTest {

  @Test
  void aFixOfAUnitWithoutAJavaElementHasNoChangeAndNoProposal() {
    ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
    parser.setSource("class A {}".toCharArray());
    CompilationUnit detached = (CompilationUnit) parser.createAST(null);
    GlassBoxFixes.Fix fix =
        new GlassBoxFixes.Fix(
            "Open 'A' for tests with @GlassBox",
            List.of(new GlassBoxFixes.Change(detached, new InsertEdit(0, "@GlassBox "))),
            List.of());

    assertThat(Proposals.change(fix)).isNull();
    assertThat(Proposals.of(List.of(fix))).isEmpty();
  }
}
