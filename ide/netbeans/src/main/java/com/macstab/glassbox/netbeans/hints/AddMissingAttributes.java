/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.List;

import javax.swing.text.Position;
import javax.swing.text.StyledDocument;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.jspecify.annotations.Nullable;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.editor.hints.ChangeInfo;
import org.netbeans.spi.editor.hints.Fix;
import org.openide.cookies.EditorCookie;
import org.openide.filesystems.FileObject;
import org.openide.loaders.DataObject;
import org.openide.text.NbDocument;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.rules.Policy;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.util.TreePath;

/**
 * Adds the attributes a declaration lacks for the rules and the project's policy (GB0110, GB0112,
 * GB0113) as empty placeholders, with the caret in the first: the author fills them in, nothing is
 * invented. The same fix as in the IntelliJ, Eclipse and VS Code plugins: the missing attributes go
 * to the end, {@code value} before {@code until}, and a lone reason gets its name once another
 * attribute joins it ({@code @GlassBox("why")} becomes {@code @GlassBox(value = "why", until =
 * "")}); a bare {@code @GlassBox} becomes the short form {@code @GlassBox("")}. On
 * {@code @GlassBoxFor} the reason is {@code reason}, and there is no {@code until} yet.
 */
final class AddMissingAttributes implements Fix {

  static final String LABEL = "Add missing GlassBox attributes";

  /**
   * The text of the file with the attributes added.
   *
   * @param text the new text of the whole file
   * @param caret the offset in {@code text} inside the first placeholder
   */
  record Edit(String text, int caret) {}

  private final FileObject file;
  private final String before;
  private final Edit edit;

  AddMissingAttributes(FileObject file, String before, Edit edit) {
    this.file = file;
    this.before = before;
    this.edit = edit;
  }

  /**
   * The attributes an annotation lacks, added to the file's text. The edit comes from {@code
   * glassbox-jdt-fixes}, as in the other IDEs, on a parse of the current text: javac's attributed
   * tree invents {@code value =} for a lone reason at a position that is wrong for an expression
   * such as {@code "a" + "b"}.
   *
   * @param info the parsed file
   * @param path the {@code @GlassBox} or {@code @GlassBoxFor} annotation
   * @param policy the project's policy
   * @return the edit, or {@code null} if nothing is missing
   */
  static @Nullable Edit compute(CompilationInfo info, TreePath path, Policy policy) {
    if (!(path.getLeaf() instanceof AnnotationTree annotation)) {
      return null;
    }
    int offset =
        (int)
            info.getTrees()
                .getSourcePositions()
                .getStartPosition(info.getCompilationUnit(), annotation);
    FileObject file = info.getFileObject();
    String text = info.getText();
    StandaloneProject project = new StandaloneProject(file);
    CompilationUnit unit = project.parseAnchor(file, text);
    List<GlassBoxFixes.Fix> fixes = GlassBoxFixes.forMissingAttributes(unit, offset, policy);
    if (fixes.isEmpty()) {
      return null;
    }
    String changed = project.apply(fixes.get(0)).get(file);
    List<Integer> placeholders = fixes.get(0).placeholders();
    // Not reached today: jdt-fixes always edits this file, and its fix always has a placeholder;
    // kept
    // so a change in that module makes the hint do nothing or use the offset instead of throwing.
    return changed == null
        ? null
        : new Edit(changed, placeholders.isEmpty() ? offset : placeholders.get(0));
  }

  @Override
  public String getText() {
    return LABEL;
  }

  @Override
  public @Nullable ChangeInfo implement() throws Exception {
    EditorCookie editor = DataObject.find(file).getLookup().lookup(EditorCookie.class);
    StyledDocument document = editor == null ? null : editor.openDocument();
    if (document == null || !document.getText(0, document.getLength()).equals(before)) {
      // The file changed since the hint was computed; its next run offers a fresh fix.
      return null;
    }
    ApplyFileEditsFix.replaceChanged(document, edit.text());
    Position caret = NbDocument.createPosition(document, edit.caret(), Position.Bias.Forward);
    return new ChangeInfo(file, caret, caret);
  }
}
