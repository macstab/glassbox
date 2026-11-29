/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdtls;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.core.resources.IFile;
import org.eclipse.core.resources.ResourcesPlugin;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.JavaCore;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.ls.core.internal.IDelegateCommandHandler;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.JavaModelProject;

/**
 * The GlassBox command of the Java language server, {@value #FIXES}: the fixes at a place of test
 * code, for the code actions of the VS Code extension.
 *
 * <p>Arguments: the document URI, the offset, the length and the kind ({@value #ACCESS} for an
 * access error, {@value #REFLECTION} for reflective access). Result: a list of fixes, each with
 * {@code title} and {@code changes}, a list of {@code uri}, {@code range} and {@code newText}.
 */
public final class GlassBoxCommandHandler implements IDelegateCommandHandler {

  static final String FIXES = "glassbox.fixes";
  static final String ACCESS = "access";
  static final String REFLECTION = "reflection";

  /** Creates the handler; the language server instantiates it. */
  public GlassBoxCommandHandler() {}

  @Override
  public Object executeCommand(String commandId, List<Object> arguments, IProgressMonitor monitor)
      throws Exception {
    if (!FIXES.equals(commandId) || arguments.size() < 4) {
      return List.of();
    }
    ICompilationUnit unit = unit(String.valueOf(arguments.get(0)));
    if (unit == null || !JavaModelProject.isTest(unit)) {
      return List.of();
    }
    int offset = ((Number) arguments.get(1)).intValue();
    int length = ((Number) arguments.get(2)).intValue();
    String source = unit.getSource();
    CompilationUnit ast = JavaModelProject.parse(unit);
    JavaModelProject project = new JavaModelProject(unit.getJavaProject());
    List<GlassBoxFixes.Fix> fixes =
        switch (String.valueOf(arguments.get(3))) {
          case ACCESS -> GlassBoxFixes.forAccessError(ast, source, offset, length, project);
          case REFLECTION -> GlassBoxFixes.forReflection(ast, source, offset, project);
          default -> List.of();
        };
    List<Object> result = new ArrayList<>();
    for (GlassBoxFixes.Fix fix : fixes) {
      Map<String, Object> converted = convert(fix);
      if (converted != null) {
        result.add(converted);
      }
    }
    return result;
  }

  private static @Nullable Map<String, Object> convert(GlassBoxFixes.Fix fix) throws Exception {
    List<Object> changes = new ArrayList<>();
    for (GlassBoxFixes.Change change : fix.changes()) {
      IJavaElement element = change.unit().getJavaElement();
      if (!(element instanceof ICompilationUnit unit) || unit.getResource() == null) {
        return null;
      }
      URI location = unit.getResource().getLocationURI();
      if (location == null) {
        return null;
      }
      Map<String, Object> edit = new LinkedHashMap<>(LspEdits.of(unit.getSource(), change.edit()));
      edit.put("uri", lspUri(location));
      changes.add(edit);
    }
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("title", fix.label());
    result.put("changes", changes);
    return result;
  }

  /**
   * {@code file:///…}, as LSP clients write file URIs; {@link URI#toString} gives {@code file:/…}.
   */
  static String lspUri(URI location) {
    return "file".equals(location.getScheme())
        ? Path.of(location).toUri().toString()
        : location.toString();
  }

  private static @Nullable ICompilationUnit unit(String uri) {
    IFile[] files =
        ResourcesPlugin.getWorkspace().getRoot().findFilesForLocationURI(URI.create(uri));
    for (IFile file : files) {
      if (JavaCore.create(file) instanceof ICompilationUnit unit) {
        return unit;
      }
    }
    return null;
  }
}
