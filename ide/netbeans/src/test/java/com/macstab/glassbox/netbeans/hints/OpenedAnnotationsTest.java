/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import javax.swing.text.BadLocationException;
import javax.swing.text.DefaultStyledDocument;
import javax.swing.text.Position;

import org.junit.jupiter.api.Test;
import org.openide.text.Annotation;
import org.openide.text.NbDocument;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;

/** The glyphs of opened members on an editor document. */
class OpenedAnnotationsTest {

  /** An editor document as NetBeans annotates it, recording the glyphs. */
  static class EditorDocument extends DefaultStyledDocument implements NbDocument.Annotatable {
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

  /**
   * As NbEditorDocument wraps each annotation: the annotation's listener refers to the document.
   */
  static final class ChainedDocument extends DefaultStyledDocument
      implements NbDocument.Annotatable {
    @Override
    public void addAnnotation(Position start, int length, Annotation annotation) {
      annotation.addPropertyChangeListener(event -> getLength());
    }

    @Override
    public void removeAnnotation(Annotation annotation) {}
  }

  @Test
  void aClosedDocumentIsNotKeptAliveByItsGlyphs() throws Exception {
    ChainedDocument document = new ChainedDocument();
    document.insertString(0, "class Calc { private int state; }", null);
    String text = document.getText(0, document.getLength());
    OpenedAnnotations.attach(
        document, text, List.of(new DeclarationChecks.Opened(text.indexOf("state"), 5, "x")));
    WeakReference<Object> reference = new WeakReference<>(document);
    document = null;

    for (int i = 0; i < 50 && reference.get() != null; i++) {
      System.gc();
      Thread.sleep(50);
    }

    assertThat(reference.get()).isNull();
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
  void skipsEveryMarkWhenTheTextChangedButKeptItsLength() throws Exception {
    EditorDocument document = new EditorDocument();
    document.insertString(0, "class Calc { @GlassBox private int state; }", null);
    int state = document.getText(0, document.getLength()).indexOf("state");
    // As long as the document's text, but another one.
    String staleText = "class Calc { @GlassBox private int other; }";

    OpenedAnnotations.attach(
        document,
        staleText,
        List.of(new DeclarationChecks.Opened(state, 5, "Opened for tests by @GlassBox")));

    assertThat(document.current).isEmpty();
  }

  @Test
  void aDocumentThatCannotBeReadGetsNoGlyphs() throws Exception {
    EditorDocument document =
        new EditorDocument() {
          @Override
          public String getText(int offset, int length) throws BadLocationException {
            throw new BadLocationException("unreadable", offset);
          }
        };
    document.insertString(0, "class Calc { @GlassBox private int state; }", null);

    OpenedAnnotations.attach(
        document,
        "class Calc { @GlassBox private int state; }",
        List.of(new DeclarationChecks.Opened(35, 5, "Opened for tests by @GlassBox")));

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
