/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Map;

import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.StyledDocument;

import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.api.java.source.JavaSource;
import org.netbeans.api.queries.FileEncodingQuery;
import org.netbeans.spi.java.hints.JavaFix;
import org.openide.filesystems.FileObject;
import org.openide.text.NbDocument;

import com.sun.source.util.TreePath;

/**
 * Writes out the new source text of one or more files, already computed (by {@code
 * glassbox-jdt-fixes}) at the time the hint fired.
 *
 * <p>{@code TransformationContext.getResourceOutput}/{@code getResourceContent} explicitly refuse
 * {@code .java} files ({@code "Cannot access Java files"}, checked by MIME type) — confirmed by
 * reading {@code org.netbeans.spi.java.hints.JavaFix}'s source; they exist only for ancillary
 * non-Java resources a fix touches alongside the code. So every file here, the current one
 * included, goes through its own {@link CompilationInfo#getDocument()} instead: the current file
 * through the {@code WorkingCopy} the fix already has, every other file through a nested, short
 * {@code JavaSource} task just to reach its {@code Document}. A document replace, not a tree
 * rewrite, because the new text already comes fully computed from {@code glassbox-jdt-fixes}; the
 * outer {@code ModificationResult} this fix runs under never touches the tree (no {@code
 * WorkingCopy.rewrite} call happens anywhere here), so its own commit afterwards has nothing to do
 * and cannot clash with this. Falls back to a plain, encoded byte write if a file has no open
 * {@code Document} (for example, a file nobody has looked at yet in a headless test).
 */
final class ApplyFileEditsFix extends JavaFix {

  private final Map<FileObject, String> newTexts;
  private final String text;

  ApplyFileEditsFix(
      CompilationInfo info, TreePath path, Map<FileObject, String> newTexts, String text) {
    super(info, path);
    this.newTexts = newTexts;
    this.text = text;
  }

  @Override
  protected String getText() {
    return text;
  }

  @Override
  protected void performRewrite(TransformationContext ctx) throws Exception {
    write(ctx.getWorkingCopy(), newTexts);
  }

  /**
   * Writes new texts: the file of the working copy through it, every other file through a short
   * modification task of its own.
   */
  static void write(CompilationInfo current, Map<FileObject, String> newTexts) throws Exception {
    FileObject currentFile = current.getFileObject();
    for (Map.Entry<FileObject, String> entry : newTexts.entrySet()) {
      FileObject file = entry.getKey();
      String newText = entry.getValue();
      if (file.equals(currentFile)) {
        replace(current, newText);
      } else {
        JavaSource.forFileObject(file).runModificationTask(copy -> replace(copy, newText)).commit();
      }
    }
  }

  private static void replace(CompilationInfo info, String newText) throws IOException {
    Document document = info.getDocument();
    if (document != null) {
      replaceChanged(document, newText);
      return;
    }
    write(info.getFileObject(), newText);
  }

  /**
   * Replaces only the region that differs, in one atomic edit: the caret, folds and the rest of the
   * document stay, and undo restores the old text in one step.
   */
  static void replaceChanged(Document document, String newText) throws IOException {
    IOException[] failure = new IOException[1];
    Runnable edit =
        () -> {
          try {
            String old = document.getText(0, document.getLength());
            int start = 0;
            int limit = Math.min(old.length(), newText.length());
            while (start < limit && old.charAt(start) == newText.charAt(start)) {
              start++;
            }
            int endOld = old.length();
            int endNew = newText.length();
            while (endOld > start
                && endNew > start
                && old.charAt(endOld - 1) == newText.charAt(endNew - 1)) {
              endOld--;
              endNew--;
            }
            if (endOld > start) {
              document.remove(start, endOld - start);
            }
            if (endNew > start) {
              document.insertString(start, newText.substring(start, endNew), null);
            }
          } catch (BadLocationException e) {
            failure[0] = new IOException(e);
          }
        };
    if (document instanceof StyledDocument styled) {
      NbDocument.runAtomic(styled, edit);
    } else {
      edit.run();
    }
    if (failure[0] != null) {
      throw failure[0];
    }
  }

  /** A file that is not open: written in its own encoding. */
  static void write(FileObject file, String newText) throws IOException {
    try (OutputStream out = file.getOutputStream()) {
      out.write(newText.getBytes(FileEncodingQuery.getEncoding(file)));
    }
  }
}
