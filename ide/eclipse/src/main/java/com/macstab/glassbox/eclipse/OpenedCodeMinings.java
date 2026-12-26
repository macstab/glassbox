/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.eclipse.core.runtime.CoreException;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IMember;
import org.eclipse.jdt.core.ISourceRange;
import org.eclipse.jdt.core.ISourceReference;
import org.eclipse.jdt.ui.JavaUI;
import org.eclipse.jface.text.BadLocationException;
import org.eclipse.jface.text.IDocument;
import org.eclipse.jface.text.ITextViewer;
import org.eclipse.jface.text.codemining.AbstractCodeMiningProvider;
import org.eclipse.jface.text.codemining.ICodeMining;
import org.eclipse.jface.text.codemining.ICodeMiningProvider;
import org.eclipse.jface.text.codemining.LineHeaderCodeMining;
import org.eclipse.search.ui.NewSearchUI;
import org.eclipse.ui.texteditor.ITextEditor;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;
import com.macstab.glassbox.jdt.fixes.TestUses;

/**
 * A line above every member {@code @GlassBox} opens, like JDT's "N references": <i>Opened for tests
 * by @GlassBox · N uses in tests</i>; a click shows exactly those uses in the Search view. Shown
 * when JDT's code minings are on ({@code plugin.xml} asks the same preference as JDT's own
 * providers).
 */
public final class OpenedCodeMinings extends AbstractCodeMiningProvider {

  /** Creates the provider; Eclipse instantiates it from {@code plugin.xml}. */
  public OpenedCodeMinings() {}

  @Override
  public CompletableFuture<List<? extends ICodeMining>> provideCodeMinings(
      ITextViewer viewer, IProgressMonitor monitor) {
    ITextEditor editor = getAdapter(ITextEditor.class);
    IDocument document = viewer.getDocument();
    return CompletableFuture.supplyAsync(() -> {
      try {
        if (editor == null
            || document == null
            || !(JavaUI.getEditorInputJavaElement(editor.getEditorInput())
                instanceof ICompilationUnit unit)) {
          return List.of();
        }
        List<ICodeMining> result = new ArrayList<>();
        for (Entry entry : minings(unit, document, monitor)) {
          result.add(new Mining(entry.line(), document, this, entry.label(), entry.element()));
        }
        return result;
      } catch (CoreException | BadLocationException e) {
        return List.of(); // the unit changed meanwhile; the next reconcile asks again
      }
    });
  }

  /**
   * The members a unit's {@code @GlassBox} opens: the line of each member's header, the label with
   * its uses in tests, and the element a click shows the references of.
   */
  static List<Entry> minings(ICompilationUnit unit, IDocument document, IProgressMonitor monitor)
      throws CoreException, BadLocationException {
    if (JavaModelProject.isTest(unit)) {
      return List.of();
    }
    String source = unit.getSource();
    if (source == null || !source.contains("GlassBox")) {
      return List.of();
    }
    List<Entry> result = new ArrayList<>();
    for (DeclarationChecks.Opened opened : DeclarationChecks.opened(JavaModelProject.parse(unit))) {
      if (monitor.isCanceled()) {
        return List.of();
      }
      IJavaElement element = TestUses.at(unit, opened.start());
      if (element == null) {
        continue;
      }
      int uses = TestUses.of(element, monitor).size();
      int line = document.getLineOfOffset(headerOffset(source, element, opened.start()));
      result.add(new Entry(line, TestUses.label(opened.message(), uses), element));
    }
    return result;
  }

  /** An opened member, at the line where its mining goes, with its label. */
  record Entry(int line, String label, IJavaElement element) {}

  /** Where the member starts: its annotations, after its Javadoc, like JDT's own lines. */
  private static int headerOffset(String source, IJavaElement element, int name)
      throws CoreException {
    if (!(element instanceof ISourceReference reference)) {
      return name;
    }
    ISourceRange range = reference.getSourceRange();
    ISourceRange javadoc = element instanceof IMember member ? member.getJavadocRange() : null;
    return headerOffset(
        source,
        range == null ? name : range.getOffset(),
        javadoc == null ? -1 : javadoc.getOffset() + javadoc.getLength());
  }

  /**
   * The first character of a declaration that is not its Javadoc.
   *
   * @param start where the declaration starts, with its Javadoc
   * @param javadocEnd where its Javadoc ends, {@code -1} if it has none
   */
  static int headerOffset(String source, int start, int javadocEnd) {
    if (javadocEnd < 0) {
      return start;
    }
    int offset = javadocEnd;
    while (offset < source.length() && Character.isWhitespace(source.charAt(offset))) {
      offset++;
    }
    return offset;
  }

  /** The line above a member; a click on it runs {@link UsesSearchQuery}. */
  static final class Mining extends LineHeaderCodeMining {

    Mining(
        int line,
        IDocument document,
        ICodeMiningProvider provider,
        String label,
        IJavaElement element)
        throws BadLocationException {
      super(
          line,
          document,
          provider,
          event -> NewSearchUI.runQueryInBackground(new UsesSearchQuery(element)));
      setLabel(label);
    }
  }
}
