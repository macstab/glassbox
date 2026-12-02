/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.Map;

import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.java.hints.JavaFix;
import org.openide.filesystems.FileObject;

import com.sun.source.util.TreePath;

/**
 * Rewrites reflective access when the user applies the fix: the fix engine runs then, on the
 * current text, not for every reflective call the editor shows a hint for. The changes are written
 * as {@link ApplyFileEditsFix} writes them.
 */
final class LazyReflectionFix extends JavaFix {

  private final String text;

  LazyReflectionFix(CompilationInfo info, TreePath path, String text) {
    super(info, path);
    this.text = text;
  }

  @Override
  protected String getText() {
    return text;
  }

  @Override
  protected void performRewrite(TransformationContext ctx) throws Exception {
    HintResult result = ReflectionHint.compute(ctx.getWorkingCopy(), ctx.getPath());
    if (result == null) {
      return;
    }
    ApplyFileEditsFix.write(ctx.getWorkingCopy(), result.newTexts());
  }

  /** For tests: the changes the fix makes, without a hints engine. */
  static Map<FileObject, String> changes(CompilationInfo info, TreePath path) {
    HintResult result = ReflectionHint.compute(info, path);
    return result == null ? Map.of() : result.newTexts();
  }
}
