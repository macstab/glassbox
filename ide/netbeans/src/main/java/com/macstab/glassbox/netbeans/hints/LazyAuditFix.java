/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.java.hints.JavaFix;
import org.openide.filesystems.FileObject;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.sun.source.util.TreePath;

/**
 * Adds {@code @GlassBoxAudit} when the user applies the fix: the parse and the edit run then, on
 * the current text, not on every hint pass over an opened element. The text is written as {@link
 * ApplyFileEditsFix} writes it, with the caret in the ticket.
 */
final class LazyAuditFix extends JavaFix {

  LazyAuditFix(CompilationInfo info, TreePath path) {
    super(info, path);
  }

  @Override
  protected String getText() {
    return GlassBoxFixes.ADD_AUDIT;
  }

  @Override
  protected void performRewrite(TransformationContext ctx) throws Exception {
    AddMissingAttributes.Edit edit = apply(ctx.getWorkingCopy(), ctx.getPath());
    if (edit != null) {
      ApplyFileEditsFix.placeCaret(ctx.getWorkingCopy().getFileObject(), edit.caret());
    }
  }

  /**
   * Writes the audit into the file of {@code info}.
   *
   * @return the edit, with the place for the caret, or {@code null} if nothing applies
   */
  static AddMissingAttributes.@Nullable Edit apply(CompilationInfo info, TreePath path)
      throws Exception {
    AddMissingAttributes.Edit edit = AddAudit.compute(info, path);
    if (edit != null) {
      ApplyFileEditsFix.write(info, Map.of(info.getFileObject(), edit.text()));
    }
    return edit;
  }

  /** For tests: the changes the fix makes, without a hints engine. */
  static Map<FileObject, String> changes(CompilationInfo info, TreePath path) {
    AddMissingAttributes.Edit edit = AddAudit.compute(info, path);
    return edit == null ? Map.of() : Map.of(info.getFileObject(), edit.text());
  }
}
