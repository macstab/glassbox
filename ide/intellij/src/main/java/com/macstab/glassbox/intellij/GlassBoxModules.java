/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.roots.TestModuleProperties;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiElement;
import com.intellij.psi.search.GlobalSearchScope;

/**
 * Whether a place belongs to a module that uses GlassBox: its annotations ({@code
 * glassbox-annotation}, {@code glassbox-api}) resolve there, or, for a test module, in its
 * production module. The fixes and reflection checks of the plugin keep out of every other project,
 * where they could only be noise.
 */
final class GlassBoxModules {

  private static final List<String> ANNOTATIONS =
      List.of("com.macstab.glassbox.GlassBox", "com.macstab.glassbox.api.GlassBoxFor");

  private GlassBoxModules() {}

  /**
   * Tells whether the module of an element uses GlassBox.
   *
   * @param element an element of the project
   * @return {@code true} if one of GlassBox's annotations resolves in its module or, for a test
   *     module, in its production module
   */
  static boolean uses(PsiElement element) {
    Module module = ModuleUtilCore.findModuleForPsiElement(element);
    return module != null && uses(module);
  }

  /**
   * Tells whether a module uses GlassBox.
   *
   * @param module a module of the project
   * @return {@code true} if one of GlassBox's annotations resolves in it or, for a test module, in
   *     its production module
   */
  static boolean uses(Module module) {
    // Gradle imports each source set as a module: the tests see the main code, but not its
    // compileOnly libraries, where glassbox-annotation usually is.
    Module production = TestModuleProperties.getInstance(module).getProductionModule();
    return resolves(module) || (production != null && resolves(production));
  }

  private static boolean resolves(Module module) {
    JavaPsiFacade facade = JavaPsiFacade.getInstance(module.getProject());
    GlobalSearchScope scope = module.getModuleWithDependenciesAndLibrariesScope(true);
    return ANNOTATIONS.stream().anyMatch(name -> facade.findClass(name, scope) != null);
  }
}
