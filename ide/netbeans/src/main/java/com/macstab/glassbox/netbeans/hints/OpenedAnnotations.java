/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;
import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.StyledDocument;

import org.netbeans.api.java.source.CancellableTask;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.api.java.source.JavaSource;
import org.netbeans.api.java.source.JavaSourceTaskFactory;
import org.netbeans.api.java.source.support.EditorAwareJavaSourceTaskFactory;
import org.openide.filesystems.FileObject;
import org.openide.text.Annotation;
import org.openide.text.NbDocument;
import org.openide.util.RequestProcessor;
import org.openide.util.lookup.ServiceProvider;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;

/**
 * Like IntelliJ's gutter icon and NetBeans' own "overrides" glyphs: a glyph in the margin of every
 * member {@code @GlassBox} opens, with "Opened for tests by @GlassBox", the reason and the uses in
 * tests ("· 2 uses in tests", {@link TestUseCounter}) as tooltip. Runs for the Java files open in
 * the editor, after the declaration checks of the file.
 */
@ServiceProvider(service = JavaSourceTaskFactory.class)
public final class OpenedAnnotations extends EditorAwareJavaSourceTaskFactory {

  /** The annotation type in the module's layer. */
  static final String TYPE = "com-macstab-glassbox-opened";

  /**
   * The glyphs on each document, replaced on every run. Weakly, in both key and value: an editor
   * document holds its annotations (and each one's listener leads back to the document), so a
   * strong value here would keep every closed document alive.
   */
  private static final Map<Document, List<WeakReference<Annotation>>> ATTACHED =
      new WeakHashMap<>();

  /**
   * Counts the uses in tests off the (uncancellable) editor parser task: it re-reads and ECJ-parses
   * every test source that might use an opened member, too slow to block the task that runs on
   * every keystroke.
   */
  private static final RequestProcessor COUNTER =
      new RequestProcessor(OpenedAnnotations.class.getName(), 1, true);

  /** Creates the factory; NetBeans instantiates it. */
  public OpenedAnnotations() {
    super(JavaSource.Phase.RESOLVED, JavaSource.Priority.LOW);
  }

  @Override
  protected CancellableTask<CompilationInfo> createTask(FileObject file) {
    return new CancellableTask<>() {
      private final Runs runs = new Runs();

      @Override
      public void cancel() {
        runs.cancel();
      }

      @Override
      public void run(CompilationInfo info) throws Exception {
        if (!(info.getDocument() instanceof StyledDocument document)) {
          return;
        }
        BooleanSupplier cancelled = runs.begin();
        String text = info.getText();
        List<DeclarationChecks.Opened> opened = marks(info);
        // The glyph appears right away, without "N uses in tests"; counting it, below, runs off
        // this task and replaces it once done.
        SwingUtilities.invokeLater(() -> attach(document, text, opened));
        if (opened.isEmpty()) {
          return;
        }
        FileObject mainFile = info.getFileObject();
        COUNTER.post(() -> count(document, mainFile, text, opened, cancelled));
      }
    };
  }

  /**
   * Counts the uses in tests of the marks and replaces the glyphs with the counted ones, unless the
   * run was cancelled meanwhile: its text may be stale by then.
   */
  static void count(
      StyledDocument document,
      FileObject mainFile,
      String text,
      List<DeclarationChecks.Opened> opened,
      BooleanSupplier cancelled) {
    List<DeclarationChecks.Opened> counted =
        TestUseCounter.withUses(mainFile, text, opened, cancelled);
    if (counted != null && !cancelled.getAsBoolean()) {
      SwingUtilities.invokeLater(() -> attach(document, text, counted));
    }
  }

  /** The members to mark: none in test code and in files without GlassBox; not yet counted. */
  static List<DeclarationChecks.Opened> marks(CompilationInfo info) {
    if (TestCode.isTestFile(info) || !info.getText().contains("GlassBox")) {
      return List.of();
    }
    return DeclarationHint.opened(info);
  }

  /**
   * Replaces the glyphs of a document; on the event dispatch thread.
   *
   * @param document the document
   * @param expectedText the text the marks' offsets were computed against; if the document's
   *     current text does not match (an edit raced the parse that produced the marks), every mark
   *     is dropped instead of attaching a stale offset to the wrong line
   * @param opened the marks
   */
  static void attach(
      StyledDocument document, String expectedText, List<DeclarationChecks.Opened> opened) {
    // The render lock: positions are created from a consistent snapshot of the document, not one
    // a concurrent edit could still be changing.
    document.render(() -> attachLocked(document, expectedText, opened));
  }

  private static void attachLocked(
      StyledDocument document, String expectedText, List<DeclarationChecks.Opened> opened) {
    synchronized (ATTACHED) {
      for (Annotation old : attached(document)) {
        NbDocument.removeAnnotation(document, old);
      }
      List<WeakReference<Annotation>> attached = new ArrayList<>();
      if (sameText(document, expectedText)) {
        for (DeclarationChecks.Opened mark : opened) {
          if (mark.start() + mark.length() > document.getLength()) {
            continue; // the text changed since; the next run marks it
          }
          try {
            Annotation annotation = new Opened(mark.message());
            NbDocument.addAnnotation(
                document, document.createPosition(mark.start()), mark.length(), annotation);
            attached.add(new WeakReference<>(annotation));
          } catch (BadLocationException e) {
            // the text changed since; the next run marks it
          }
        }
      }
      ATTACHED.put(document, attached);
    }
  }

  private static boolean sameText(StyledDocument document, String expectedText) {
    try {
      return document.getLength() == expectedText.length()
          && document.getText(0, document.getLength()).equals(expectedText);
    } catch (BadLocationException e) {
      return false;
    }
  }

  /** The glyphs currently on a document, for tests. */
  static List<Annotation> attached(Document document) {
    synchronized (ATTACHED) {
      return ATTACHED.getOrDefault(document, List.of()).stream()
          .map(WeakReference::get)
          .filter(Objects::nonNull)
          .toList();
    }
  }

  /**
   * The cancellation of a task's runs. NetBeans reuses one task for every run of a file and calls
   * {@code cancel()} on the run it supersedes, so each run gets a flag of its own: a cancel must
   * not leave the next run cancelled before it starts.
   */
  static final class Runs {
    private final AtomicReference<AtomicBoolean> current =
        new AtomicReference<>(new AtomicBoolean());

    /**
     * Starts a run and cancels the one it supersedes, which may still be counting; the answer turns
     * {@code true} when this run is cancelled.
     */
    BooleanSupplier begin() {
      AtomicBoolean token = new AtomicBoolean();
      current.getAndSet(token).set(true);
      return token::get;
    }

    /** Cancels the run in progress, if any. */
    void cancel() {
      current.get().set(true);
    }
  }

  /** The glyph of one opened member. */
  static final class Opened extends Annotation {
    private final String description;

    Opened(String description) {
      this.description = description;
    }

    @Override
    public String getAnnotationType() {
      return TYPE;
    }

    @Override
    public String getShortDescription() {
      return description;
    }
  }
}
