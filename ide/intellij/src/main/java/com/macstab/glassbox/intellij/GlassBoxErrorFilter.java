/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.Optional;

import com.intellij.java.codeserver.highlighting.JavaErrorFilter;
import com.intellij.java.codeserver.highlighting.errors.JavaCompilationError;
import com.intellij.java.codeserver.highlighting.errors.JavaErrorKinds;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaResolveResult;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMember;

/**
 * Suppresses the access errors that GlassBox makes go away in the build: test code using an
 * element opened by {@code @GlassBox} or {@code @GlassBoxFor}, where the GlassBox rules allow it.
 * Main code and every access the rules do not allow keep their errors.
 */
public final class GlassBoxErrorFilter implements JavaErrorFilter {

  /** Creates the filter; the platform instantiates it. */
  public GlassBoxErrorFilter() {}

  @Override
  @SuppressWarnings("unchecked")
  public boolean shouldSuppressError(PsiFile file, JavaCompilationError<?, ?> error) {
    if (file == null || !isTestCode(file)) {
      return false;
    }
    Optional<JavaCompilationError<PsiElement, JavaResolveResult>> access =
        error.forKind(
            JavaErrorKinds.ACCESS_PRIVATE,
            JavaErrorKinds.ACCESS_PROTECTED,
            JavaErrorKinds.ACCESS_PACKAGE_LOCAL);
    if (access.isPresent()) {
      PsiElement target = access.get().context().getElement();
      return target instanceof PsiMember member
          && OpenedMembers.allows(access.get().psi(), member);
    }
    Optional<JavaCompilationError<PsiElement, PsiClass>> type =
        error.forKind(JavaErrorKinds.CLASS_NOT_ACCESSIBLE, JavaErrorKinds.TYPE_INACCESSIBLE);
    return type.isPresent() && OpenedMembers.allows(type.get().psi(), type.get().context());
  }

  static boolean isTestCode(PsiFile file) {
    VirtualFile virtualFile = file.getOriginalFile().getVirtualFile();
    return virtualFile != null
        && ProjectFileIndex.getInstance(file.getProject()).isInTestSourceContent(virtualFile);
  }
}
