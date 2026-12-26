/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.jetbrains.annotations.Nullable;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMember;
import com.intellij.psi.search.DelegatingGlobalSearchScope;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.SearchScope;
import com.intellij.psi.search.UseScopeEnlarger;

/**
 * Tests use the members {@code @GlassBox} or a {@code @GlassBoxFor} in the test opens: IntelliJ
 * limits the use scope of a private member to its file and of a package-private one to its package,
 * so Find Usages, the gutter icon and rename would miss the tests. Their use scope also covers the
 * project's test code ({@link #testScope}).
 */
public final class OpenedUseScope extends UseScopeEnlarger {

  /** Creates the enlarger; the platform instantiates it. */
  public OpenedUseScope() {}

  @Override
  public @Nullable SearchScope getAdditionalUseScope(PsiElement element) {
    return element instanceof PsiMember member
            && (OpenedMembers.openedByGlassBox(member) || OpenedMembers.openedByGlassBoxFor(member))
        ? testScope(member.getProject())
        : null;
  }

  /**
   * The project's test code as the build decides it, file by file with the policy of the file's own
   * module: below the policy's test source roots, else IntelliJ's own test sources. The roots may
   * be directories the IDE knows as main code. Two scopes of a project are equal, as they decide
   * the same.
   *
   * @param project the project to search
   * @return the scope of the test files
   */
  static GlobalSearchScope testScope(Project project) {
    ProjectFileIndex index = ProjectFileIndex.getInstance(project);
    // Looked up once per module: a search asks for every file. A file may have no module.
    Map<@Nullable Module, List<String>> roots = Collections.synchronizedMap(new HashMap<>());
    return new DelegatingGlobalSearchScope(GlobalSearchScope.projectScope(project)) {
      @Override
      public boolean contains(VirtualFile file) {
        return super.contains(file)
            && GlassBoxErrorFilter.isTestCode(
                roots.computeIfAbsent(
                    index.getModuleForFile(file, false),
                    module -> PolicyLookup.of(module).testSourceRoots()),
                file.getPath(),
                index.isInTestSourceContent(file));
      }
    };
  }
}
