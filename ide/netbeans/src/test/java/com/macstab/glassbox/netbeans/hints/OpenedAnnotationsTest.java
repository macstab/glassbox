/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.Position;

import org.junit.jupiter.api.Test;
import org.openide.text.Annotation;
import org.openide.text.NbDocument;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;

/** The glyphs of opened members on an editor document. */
class OpenedAnnotationsTest {

  /** An editor document as NetBeans annotates it, recording the glyphs. */
  static final class EditorDocument extends DefaultStyledDocument
      implements NbDocument.Annotatable {
    final List<String> glyphs = new ArrayList<>();
    final List<Annotation> current = new ArrayList<>();

    @Override
    public void addAnnotation(Position start, int length, Annotation annotation) {
      current.add(annotation);
      glyphs.add(
          start.getOffset()
              + "+"
              + length
              + " "
              + annotation.getAnnotationType()
              + " "
              + annotation.getShortDescription());
    }

    @Override
    public void removeAnnotation(Annotation annotation) {
      current.remove(annotation);
    }
  }

  @Test
  void marksOpenedMembersAndReplacesTheGlyphsOnEveryRun() throws Exception {
    EditorDocument document = new EditorDocument();
    document.insertString(0, "class Calc { @GlassBox(\"why\") private int state; int x; }", null);
    String text = document.getText(0, document.getLength());
    int state = text.indexOf("state");

    OpenedAnnotations.attach(
        document,
        text,
        List.of(new DeclarationChecks.Opened(state, 5, "Opened for tests by @GlassBox: why")));
    OpenedAnnotations.attach(
        document,
        text,
        List.of(new DeclarationChecks.Opened(state, 5, "Opened for tests by @GlassBox")));

    assertThat(document.glyphs)
        .containsExactly(
            state + "+5 com-macstab-glassbox-opened Opened for tests by @GlassBox: why",
            state + "+5 com-macstab-glassbox-opened Opened for tests by @GlassBox");
    assertThat(document.current).hasSize(1);
    assertThat(OpenedAnnotations.attached(document)).isEqualTo(document.current);
  }

  @Test
  void skipsMarksBeyondAChangedText() throws Exception {
    EditorDocument document = new EditorDocument();
    document.insertString(0, "class A {}", null);
    String text = document.getText(0, document.getLength());

    OpenedAnnotations.attach(document, text, List.of(new DeclarationChecks.Opened(40, 5, "x")));

    assertThat(document.current).isEmpty();
  }

  @Test
  void skipsEveryMarkWhenTheDocumentNoLongerMatchesTheTextTheyWereComputedFrom() throws Exception {
    EditorDocument document = new EditorDocument();
    document.insertString(0, "class Calc { @GlassBox private int state; }", null);
    int state = document.getText(0, document.getLength()).indexOf("state");
    // A stale snapshot: an edit raced the parse that computed this mark's offset.
    String staleText = "class Calc { @GlassBox private int renamed; }";

    OpenedAnnotations.attach(
        document,
        staleText,
        List.of(new DeclarationChecks.Opened(state, 5, "Opened for tests by @GlassBox")));

    assertThat(document.current).isEmpty();
  }

  @Test
  void aCancelledRunDoesNotCancelTheNextRun() {
    OpenedAnnotations.Runs runs = new OpenedAnnotations.Runs();
    BooleanSupplier first = runs.begin();

    runs.cancel();
    BooleanSupplier second = runs.begin();

    assertThat(first.getAsBoolean()).isTrue();
    assertThat(second.getAsBoolean()).isFalse();
    runs.cancel();
    assertThat(second.getAsBoolean()).isTrue();
  }

  @Test
  void aNewRunCancelsTheRunItSupersedes() {
    OpenedAnnotations.Runs runs = new OpenedAnnotations.Runs();
    BooleanSupplier first = runs.begin();

    BooleanSupplier second = runs.begin();

    assertThat(first.getAsBoolean()).isTrue();
    assertThat(second.getAsBoolean()).isFalse();
  }
}
