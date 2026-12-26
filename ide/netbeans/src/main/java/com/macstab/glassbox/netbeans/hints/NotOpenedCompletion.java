/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import javax.swing.text.BadLocationException;
import javax.swing.text.Document;
import javax.swing.text.JTextComponent;
import javax.swing.text.StyledDocument;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.jspecify.annotations.Nullable;
import org.netbeans.api.editor.completion.Completion;
import org.netbeans.api.editor.mimelookup.MimeRegistration;
import org.netbeans.spi.editor.completion.CompletionItem;
import org.netbeans.spi.editor.completion.CompletionProvider;
import org.netbeans.spi.editor.completion.CompletionResultSet;
import org.netbeans.spi.editor.completion.CompletionTask;
import org.netbeans.spi.editor.completion.support.AsyncCompletionQuery;
import org.netbeans.spi.editor.completion.support.AsyncCompletionTask;
import org.netbeans.spi.editor.completion.support.CompletionUtilities;
import org.openide.cookies.EditorCookie;
import org.openide.filesystems.FileObject;
import org.openide.loaders.DataObject;
import org.openide.text.NbDocument;
import org.openide.util.RequestProcessor;

import com.macstab.glassbox.jdt.fixes.AnnotationCompletions;
import com.macstab.glassbox.jdt.fixes.GlassBoxCompletions;
import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.rules.Policy;

/**
 * Offers, after {@code value.} in test code, the members the test cannot use yet that GlassBox can
 * open, below Java's own items and greyed, marked "(not opened: choosing it opens it
 * with @GlassBox)"; choosing one inserts it and opens it like the quick fix. The members and the
 * fix come from {@code glassbox-jdt-fixes}, as in the other IDEs.
 */
@MimeRegistration(mimeType = "text/x-java", service = CompletionProvider.class)
public final class NotOpenedCompletion implements CompletionProvider {

  private static final RequestProcessor OPENER = new RequestProcessor(NotOpenedCompletion.class);

  /** How far back from the caret the start of an annotation's arguments is looked for. */
  private static final int ARGUMENT_WINDOW = 4000;

  private static final Logger LOG = Logger.getLogger(NotOpenedCompletion.class.getName());

  /** Creates the provider; NetBeans instantiates it. */
  public NotOpenedCompletion() {}

  @Override
  public @Nullable CompletionTask createTask(int queryType, JTextComponent component) {
    if (queryType != COMPLETION_QUERY_TYPE) {
      return null;
    }
    return new AsyncCompletionTask(
        new AsyncCompletionQuery() {
          @Override
          protected void query(CompletionResultSet result, Document document, int caret) {
            try {
              result.addAllItems(itemsAt(document, caret));
            } finally {
              result.finish();
            }
          }
        },
        component);
  }

  /**
   * What the popup offers at the caret of a document: the members not opened yet in test code of a
   * project that uses GlassBox, and the values inside the arguments of a GlassBox annotation.
   */
  static List<CompletionItem> itemsAt(Document document, int caret) {
    List<CompletionItem> result = new ArrayList<>();
    try {
      FileObject file = fileOf(document);
      if (file != null) {
        String text = document.getText(0, document.getLength());
        if (TestCode.isTestFile(file) && GlassBoxProject.uses(file)) {
          result.addAll(items(file, text, caret, new StandaloneProject(file)));
        }
        result.addAll(annotationItems(text, caret, TestCode.policy(file)));
      }
    } catch (BadLocationException e) {
      // the text changed meanwhile: nothing to offer
    }
    return result;
  }

  @Override
  public int getAutoQueryTypes(JTextComponent component, String typedText) {
    if (typedText.endsWith(".")) {
      return COMPLETION_QUERY_TYPE;
    }
    // The quote and the equals sign open the arguments of GlassBox's annotations, and only
    // there: anywhere else Java's own popup would open after every assignment.
    return (typedText.endsWith("\"") || typedText.endsWith("=")) && inGlassBoxArguments(component)
        ? COMPLETION_QUERY_TYPE
        : 0;
  }

  /** Whether the caret stands where an annotation's argument offers something. */
  private static boolean inGlassBoxArguments(JTextComponent component) {
    Document document = component.getDocument();
    int caret = component.getCaretPosition();
    try {
      int start = Math.max(0, caret - ARGUMENT_WINDOW);
      String text = document.getText(start, caret - start);
      FileObject file = fileOf(document);
      Policy policy = file == null ? Policy.defaults() : TestCode.policy(file);
      return !annotationItems(text, text.length(), policy).isEmpty();
    } catch (BadLocationException e) {
      return false;
    }
  }

  /**
   * The items at the caret: the members after the dot before it, whose names start with what was
   * typed after the dot.
   */
  static List<Item> items(FileObject file, String text, int caret, StandaloneProject project) {
    int dot = dotBefore(text, caret);
    if (dot < 0) {
      return List.of();
    }
    String prefix = text.substring(dot + 1, caret);
    CompilationUnit unit = project.parseAnchor(file, text);
    List<Item> result = new ArrayList<>();
    for (GlassBoxCompletions.Item member : GlassBoxCompletions.notOpened(unit, dot, project)) {
      if (member.name().startsWith(prefix)) {
        result.add(new Item(member, file, dot + 1));
      }
    }
    return result;
  }

  /**
   * The items inside the arguments of a GlassBox annotation at the caret: the conflicts for {@code
   * accept}, the risks of {@code @GlassBoxAudit} and the versions for {@code until}.
   */
  static List<AnnotationItem> annotationItems(String text, int caret, Policy policy) {
    AnnotationCompletions.Completions completions = AnnotationCompletions.at(text, caret, policy);
    List<AnnotationItem> result = new ArrayList<>();
    for (AnnotationCompletions.Item item : completions.items()) {
      result.add(new AnnotationItem(item, completions.replaceStart()));
    }
    return result;
  }

  /**
   * The dot a member completion starts after: the caret stands behind {@code calc.} or {@code
   * calc.st}; -1 if not.
   */
  static int dotBefore(String text, int caret) {
    int i = caret;
    while (i > 0 && Character.isJavaIdentifierPart(text.charAt(i - 1))) {
      i--;
    }
    return i > 0 && text.charAt(i - 1) == '.' ? i - 1 : -1;
  }

  /**
   * The new texts that open the member named at {@code start} of a test file, like the first quick
   * fix on its access error; empty if nothing opens it.
   */
  static Map<FileObject, String> opening(
      FileObject file, String text, int start, StandaloneProject project) {
    CompilationUnit unit = project.parseAnchor(file, text);
    List<GlassBoxFixes.Fix> fixes = GlassBoxFixes.forAccessError(unit, text, start, 0, project);
    return fixes.isEmpty() ? Map.of() : project.apply(fixes.get(0));
  }

  private static @Nullable FileObject fileOf(Document document) {
    Object source = document.getProperty(Document.StreamDescriptionProperty);
    if (source instanceof DataObject data) {
      return data.getPrimaryFile();
    }
    return source instanceof FileObject file ? file : null;
  }

  /** A suggestion inside a GlassBox annotation: it replaces what was typed since {@code start}. */
  static final class AnnotationItem implements CompletionItem {
    private final AnnotationCompletions.Item item;
    private final int start;

    AnnotationItem(AnnotationCompletions.Item item, int start) {
      this.item = item;
      this.start = start;
    }

    /** What choosing it inserts, for tests. */
    String text() {
      return item.text();
    }

    @Override
    public void defaultAction(JTextComponent component) {
      Completion.get().hideAll();
      Document document = component.getDocument();
      int removeLength = Math.max(0, component.getCaretPosition() - start);
      Runnable edit =
          () -> {
            try {
              document.remove(start, removeLength);
              document.insertString(start, item.text(), null);
            } catch (BadLocationException e) {
              LOG.log(Level.INFO, "GlassBox: cannot insert \"" + item.text() + "\"", e);
            }
          };
      // One undo step for the remove and the insert together.
      if (document instanceof StyledDocument styled) {
        NbDocument.runAtomic(styled, edit);
      } else {
        edit.run();
      }
    }

    @Override
    public void processKeyEvent(KeyEvent event) {}

    @Override
    public int getPreferredWidth(Graphics graphics, Font font) {
      return CompletionUtilities.getPreferredWidth(item.label(), "GlassBox", graphics, font);
    }

    @Override
    public void render(
        Graphics graphics,
        Font font,
        Color color,
        Color background,
        int width,
        int height,
        boolean selected) {
      CompletionUtilities.renderHtml(
          null, item.label(), "GlassBox", graphics, font, color, width, height, selected);
    }

    @Override
    public @Nullable CompletionTask createDocumentationTask() {
      return null;
    }

    @Override
    public @Nullable CompletionTask createToolTipTask() {
      return null;
    }

    @Override
    public boolean instantSubstitution(JTextComponent component) {
      return false;
    }

    @Override
    public int getSortPriority() {
      // Above Java's own items: these are the ones that fit the attribute.
      return 100;
    }

    @Override
    public CharSequence getSortText() {
      return item.text();
    }

    @Override
    public CharSequence getInsertPrefix() {
      return item.text();
    }
  }

  /** A member the test cannot use yet. */
  static final class Item implements CompletionItem {
    private final GlassBoxCompletions.Item member;
    private final FileObject file;
    private final int start;

    Item(GlassBoxCompletions.Item member, FileObject file, int start) {
      this.member = member;
      this.file = file;
      this.start = start;
    }

    /** The member, for tests. */
    GlassBoxCompletions.Item member() {
      return member;
    }

    @Override
    public void defaultAction(JTextComponent component) {
      Completion.get().hideAll();
      Document document = component.getDocument();
      String insert = member.name() + (member.method() ? "()" : "");
      int removeLength = Math.max(0, component.getCaretPosition() - start);
      boolean[] inserted = {true};
      Runnable edit =
          () -> {
            try {
              document.remove(start, removeLength);
              document.insertString(start, insert, null);
            } catch (BadLocationException e) {
              LOG.log(Level.INFO, "GlassBox: cannot insert \"" + insert + "\"", e);
              inserted[0] = false;
            }
          };
      // One undo step for the remove and the insert together.
      if (document instanceof StyledDocument styled) {
        NbDocument.runAtomic(styled, edit);
      } else {
        edit.run();
      }
      if (!inserted[0]) {
        return;
      }
      if (member.method() && !"()".equals(member.parameters())) {
        component.setCaretPosition(start + insert.length() - 1);
      }
      OPENER.post(() -> open(document));
    }

    private void open(Document document) {
      try {
        String text = document.getText(0, document.getLength());
        Map<FileObject, String> texts = opening(file, text, start, new StandaloneProject(file));
        for (Map.Entry<FileObject, String> entry : texts.entrySet()) {
          boolean own = entry.getKey().equals(file);
          Document target = own ? document : openDocument(entry.getKey());
          if (target != null) {
            ApplyFileEditsFix.replaceChanged(target, own ? text : null, entry.getValue());
          } else {
            ApplyFileEditsFix.write(entry.getKey(), entry.getValue());
          }
        }
      } catch (Exception e) {
        // nothing opened; the access error and its quick fix remain
        LOG.log(Level.INFO, "GlassBox: cannot open " + member.name(), e);
      }
    }

    private static @Nullable Document openDocument(FileObject file) {
      try {
        EditorCookie editor = DataObject.find(file).getLookup().lookup(EditorCookie.class);
        return editor == null ? null : editor.getDocument();
      } catch (Exception e) {
        return null;
      }
    }

    @Override
    public void processKeyEvent(KeyEvent event) {}

    @Override
    public int getPreferredWidth(Graphics graphics, Font font) {
      return CompletionUtilities.getPreferredWidth(left(), right(), graphics, font);
    }

    @Override
    public void render(
        Graphics graphics,
        Font font,
        Color color,
        Color background,
        int width,
        int height,
        boolean selected) {
      CompletionUtilities.renderHtml(
          null, left(), right(), graphics, font, color, width, height, selected);
    }

    private String left() {
      return "<font color=#808080>" + escape(member.name() + member.parameters()) + "</font>";
    }

    private String right() {
      return "<font color=#808080>"
          + escape(member.type() + "  (not opened: choosing it opens it with " + member.how() + ")")
          + "</font>";
    }

    private static String escape(String text) {
      return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    @Override
    public @Nullable CompletionTask createDocumentationTask() {
      return null;
    }

    @Override
    public @Nullable CompletionTask createToolTipTask() {
      return null;
    }

    @Override
    public boolean instantSubstitution(JTextComponent component) {
      return false;
    }

    @Override
    public int getSortPriority() {
      // Below Java's own items, which the test can use already.
      return 10_000;
    }

    @Override
    public CharSequence getSortText() {
      return member.name();
    }

    @Override
    public CharSequence getInsertPrefix() {
      return member.name();
    }
  }
}
