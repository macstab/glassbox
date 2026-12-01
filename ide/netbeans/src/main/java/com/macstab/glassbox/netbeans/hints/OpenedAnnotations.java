/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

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

  /** The glyphs on each document, replaced on every run. */
  private static final Map<Document, List<Annotation>> ATTACHED = new WeakHashMap<>();

  /** Creates the factory; NetBeans instantiates it. */
  public OpenedAnnotations() {
    super(JavaSource.Phase.RESOLVED, JavaSource.Priority.LOW);
  }

  @Override
  protected CancellableTask<CompilationInfo> createTask(FileObject file) {
    return new CancellableTask<>() {
      @Override
      public void cancel() {}

      @Override
      public void run(CompilationInfo info) throws Exception {
        if (!(info.getDocument() instanceof StyledDocument document)) {
          return;
        }
        List<DeclarationChecks.Opened> opened = marks(info);
        SwingUtilities.invokeLater(() -> attach(document, opened));
      }
    };
  }

  /** The members to mark: none in test code and in files without GlassBox. */
  static List<DeclarationChecks.Opened> marks(CompilationInfo info) {
    if (TestCode.isTestFile(info) || !info.getText().contains("GlassBox")) {
      return List.of();
    }
    return TestUseCounter.withUses(
        info.getFileObject(), info.getText(), DeclarationHint.opened(info));
  }

  /** Replaces the glyphs of a document; on the event dispatch thread. */
  static void attach(StyledDocument document, List<DeclarationChecks.Opened> opened) {
    synchronized (ATTACHED) {
      for (Annotation old : ATTACHED.getOrDefault(document, List.of())) {
        NbDocument.removeAnnotation(document, old);
      }
      List<Annotation> attached = new ArrayList<>();
      for (DeclarationChecks.Opened mark : opened) {
        if (mark.start() + mark.length() > document.getLength()) {
          continue; // the text changed since; the next run marks it
        }
        try {
          Annotation annotation = new Opened(mark.message());
          NbDocument.addAnnotation(
              document, document.createPosition(mark.start()), mark.length(), annotation);
          attached.add(annotation);
        } catch (BadLocationException e) {
          // the text changed since; the next run marks it
        }
      }
      ATTACHED.put(document, attached);
    }
  }

  /** The glyphs currently on a document, for tests. */
  static List<Annotation> attached(Document document) {
    synchronized (ATTACHED) {
      return List.copyOf(ATTACHED.getOrDefault(document, List.of()));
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
