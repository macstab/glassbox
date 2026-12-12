/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.eclipse.text.edits.InsertEdit;
import org.eclipse.text.edits.MultiTextEdit;
import org.eclipse.text.edits.ReplaceEdit;
import org.junit.jupiter.api.Test;

/** Eclipse edits as LSP edits. */
class LspEditsTest {

  @Test
  void anEditBecomesTheChangedRegion() {
    String source = "class A {\n  int x;\n  int y;\n}\n";
    MultiTextEdit edit = new MultiTextEdit();
    edit.addChild(new InsertEdit(source.indexOf("int x"), "@GlassBox "));
    edit.addChild(new ReplaceEdit(source.indexOf("y;"), 1, "z"));

    Map<String, Object> lsp = LspEdits.of(source, edit);

    assertThat(lsp.get("range"))
        .isEqualTo(
            Map.of(
                "start", Map.of("line", 1, "character", 2),
                "end", Map.of("line", 2, "character", 7)));
    assertThat(lsp.get("newText")).isEqualTo("@GlassBox int x;\n  int z");
  }

  @Test
  void valuesToFillBecomeTabStopsOfASnippet() {
    String source = "class A { @GlassBox(\"${x}\") int x; }";
    MultiTextEdit edit = new MultiTextEdit();
    int value = source.indexOf("\"${x}\"");
    edit.addChild(new InsertEdit(value, "value = "));
    edit.addChild(new InsertEdit(value + 6, ", until = \"\""));
    String after = "class A { @GlassBox(value = \"${x}\", until = \"\") int x; }";

    Map<String, Object> lsp =
        LspEdits.withPlaceholders(source, edit, List.of(after.indexOf("until = \"") + 9));

    assertThat(lsp.get("newText")).isEqualTo("value = \"${x}\", until = \"");
    assertThat(lsp.get("snippet")).isEqualTo("value = \"\\${x\\}\", until = \"$1");
  }

  @Test
  void aValueOutsideTheChangedTextGetsNoTabStop() {
    String source = "class A { int x; }";
    InsertEdit edit = new InsertEdit(source.indexOf("int x"), "@GlassBox ");
    String after = "class A { @GlassBox int x; }";

    // The first offset lies before the edit, the second after the end of the changed text: the
    // snippet is the new text with no tab stop, rather than a cut at a wrong place.
    Map<String, Object> lsp = LspEdits.withPlaceholders(source, edit, List.of(0, after.length()));

    assertThat(lsp.get("newText")).isEqualTo("@GlassBox ");
    assertThat(lsp.get("snippet")).isEqualTo("@GlassBox ");
  }

  @Test
  void theEditIsNotConsumed() {
    InsertEdit edit = new InsertEdit(0, "x");
    LspEdits.of("a", edit);
    assertThat(LspEdits.of("a", edit).get("newText")).isEqualTo("x");
  }

  @Test
  void positionsCountWindowsAndOldMacLineEnds() {
    assertThat(LspEdits.position("a\r\nb\rc", 5)).isEqualTo(Map.of("line", 2, "character", 0));
    assertThat(LspEdits.position("a\r\nbc", 5)).isEqualTo(Map.of("line", 1, "character", 2));
  }

  @Test
  void offsetIsTheInverseOfPosition() {
    String source = "class A {\n  int x;\n  int y;\n}\n";
    int offset = source.indexOf("int y");
    Map<String, Object> position = LspEdits.position(source, offset);

    assertThat(LspEdits.offset(source, (int) position.get("line"), (int) position.get("character")))
        .isEqualTo(offset);
  }

  @Test
  void offsetCountsWindowsAndOldMacLineEnds() {
    assertThat(LspEdits.offset("a\r\nb\rc", 2, 0)).isEqualTo(5);
  }

  @Test
  void offsetClampsToTheEndOfTheText() {
    assertThat(LspEdits.offset("ab", 0, 5)).isEqualTo(2);
    assertThat(LspEdits.offset("ab", 9, 0)).isEqualTo(2);
  }

  @Test
  void anInsertAtTheEnd() {
    assertThat(LspEdits.between("ab", "abc"))
        .isEqualTo(
            Map.of(
                "range",
                Map.of(
                    "start", Map.of("line", 0, "character", 2),
                    "end", Map.of("line", 0, "character", 2)),
                "newText",
                "c"));
  }
}
