/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.java.hints.JavaFix;
import org.openide.awt.StatusDisplayer;
import org.openide.filesystems.FileObject;

import com.sun.source.util.TreePath;

/**
 * Opens an element for tests when the user applies the fix: the fix engine runs then, on the
 * current text, not for every access error the editor shows. The changes are written as {@link
 * ApplyFileEditsFix} writes them.
 */
final class LazyOpenFix extends JavaFix {

  private static final Logger LOG = Logger.getLogger(LazyOpenFix.class.getName());

  private final String text;
  private final int index;

  LazyOpenFix(CompilationInfo info, TreePath path, String text, int index) {
    super(info, path);
    this.text = text;
    this.index = index;
  }

  @Override
  protected String getText() {
    return text;
  }

  @Override
  protected void performRewrite(TransformationContext ctx) throws Exception {
    HintResult result = OpenForTests.compute(ctx.getWorkingCopy(), ctx.getPath(), index);
    if (result == null) {
      // The warning offered this fix on a stale snapshot (the element already opened meanwhile,
      // or the error gone); say so instead of leaving the user with a fix that silently did
      // nothing.
      String message = "GlassBox: nothing to open here any more for \"" + text + "\"";
      LOG.log(Level.INFO, message);
      StatusDisplayer.getDefault().setStatusText(message);
      return;
    }
    ApplyFileEditsFix.write(ctx.getWorkingCopy(), result.newTexts());
  }

  /** For tests: the changes the fix at {@code index} makes, without a hints engine. */
  static Map<FileObject, String> changes(CompilationInfo info, TreePath path, int index) {
    HintResult result = OpenForTests.compute(info, path, index);
    return result == null ? Map.of() : result.newTexts();
  }
}
