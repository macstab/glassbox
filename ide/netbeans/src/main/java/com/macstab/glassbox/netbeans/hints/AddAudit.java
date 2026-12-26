/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.List;
import java.util.Map;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.jspecify.annotations.Nullable;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.editor.hints.ErrorDescription;
import org.netbeans.spi.editor.hints.Severity;
import org.netbeans.spi.java.hints.ErrorDescriptionFactory;
import org.netbeans.spi.java.hints.Hint;
import org.netbeans.spi.java.hints.HintContext;
import org.netbeans.spi.java.hints.TriggerTreeKind;
import org.openide.filesystems.FileObject;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;

/**
 * Offers, on an element that {@code @GlassBox} opens in main code, the optional
 * {@code @GlassBoxAudit} with the lowest risk and an empty ticket, the caret in the ticket. A hint
 * of the lightbulb, never applied on its own and never where an audit exists already; the edit
 * comes from {@code glassbox-jdt-fixes}, as in the Eclipse and VS Code plugins.
 */
@Hint(
    displayName = "Add @GlassBoxAudit to an opened element",
    description = "Offers the optional @GlassBoxAudit on an element that @GlassBox opens",
    category = "glassbox",
    severity = Severity.HINT)
public final class AddAudit {

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  private static final String GLASSBOX_AUDIT = "com.macstab.glassbox.GlassBoxAudit";

  private AddAudit() {}

  /**
   * Offers the audit on a declaration that {@code @GlassBox} opens.
   *
   * @param ctx the hint context, at a type, method or field
   * @return the hint with its fix, or {@code null} where nothing applies
   */
  @TriggerTreeKind({Tree.Kind.CLASS, Tree.Kind.METHOD, Tree.Kind.VARIABLE})
  public static @Nullable ErrorDescription run(HintContext ctx) {
    if (!applies(ctx.getInfo(), ctx.getPath())) {
      return null;
    }
    return ErrorDescriptionFactory.forName(
        ctx,
        ctx.getPath(),
        GlassBoxFixes.ADD_AUDIT,
        new LazyAuditFix(ctx.getInfo(), ctx.getPath()).toEditorFix());
  }

  /** Whether the audit can be offered: an opened element in main code without an audit. */
  static boolean applies(CompilationInfo info, TreePath path) {
    if (TestCode.isTestFile(info)) {
      return false;
    }
    Element element = info.getTrees().getElement(path);
    return element != null && has(element, GLASSBOX) && !has(element, GLASSBOX_AUDIT);
  }

  /**
   * The file's text with the audit added to the declaration at {@code path}.
   *
   * @param info the parsed file
   * @param path a type, method or field
   * @return the edit, or {@code null} if the element is not opened by {@code @GlassBox} in main
   *     code, or has an audit already
   */
  static AddMissingAttributes.@Nullable Edit compute(CompilationInfo info, TreePath path) {
    if (!applies(info, path)) {
      return null;
    }
    FileObject file = info.getFileObject();
    String text = info.getText();
    // The start of the declaration is in its header: before the modifiers and the annotations.
    int offset =
        (int)
            info.getTrees()
                .getSourcePositions()
                .getStartPosition(info.getCompilationUnit(), path.getLeaf());
    StandaloneProject project = new StandaloneProject(file);
    CompilationUnit unit = project.parseAnchor(file, text);
    List<GlassBoxFixes.Fix> fixes = GlassBoxFixes.forAudit(unit, text, offset);
    if (fixes.isEmpty()) {
      return null;
    }
    Map<FileObject, String> texts = project.apply(fixes.get(0));
    String changed = texts.get(file);
    List<Integer> placeholders = fixes.get(0).placeholders();
    // Not reached today: jdt-fixes always edits this file, and its fix always has a placeholder;
    // kept
    // so a change in that module makes the hint do nothing or use the offset instead of throwing.
    return changed == null
        ? null
        : new AddMissingAttributes.Edit(
            changed, placeholders.isEmpty() ? offset : placeholders.get(0));
  }

  private static boolean has(Element element, String annotation) {
    for (AnnotationMirror mirror : element.getAnnotationMirrors()) {
      // The type test always holds today: javac gives even an unresolved annotation a class symbol;
      // kept as the pattern match's guard.
      if (mirror.getAnnotationType().asElement() instanceof TypeElement type
          && annotation.equals(type.getQualifiedName().toString())) {
        return true;
      }
    }
    return false;
  }
}
