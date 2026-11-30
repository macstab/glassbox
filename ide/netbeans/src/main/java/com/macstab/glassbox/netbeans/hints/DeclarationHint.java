/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.editor.hints.ErrorDescription;
import org.netbeans.spi.editor.hints.ErrorDescriptionFactory;
import org.netbeans.spi.editor.hints.Severity;
import org.netbeans.spi.java.hints.Hint;
import org.netbeans.spi.java.hints.HintContext;
import org.netbeans.spi.java.hints.TriggerTreeKind;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;
import com.macstab.glassbox.rules.Policy;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;

/**
 * The declaration checks of the build on {@code @GlassBox} and {@code @GlassBoxFor} while typing,
 * with their rule ids and the build's severities: the same checks as the Eclipse, VS Code and
 * IntelliJ plugins ({@code glassbox-jdt-fixes}). The checks of a file run once per text, however
 * many annotations it has.
 */
@Hint(
    displayName = "GlassBox declaration problems",
    description = "The checks of the GlassBox build on @GlassBox and @GlassBoxFor, with rule ids",
    category = "glassbox")
public final class DeclarationHint {

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  private static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";

  /** The problems of the last text of each file. */
  private static final Map<String, Checked> CHECKED = new ConcurrentHashMap<>();

  /** Not a record: the annotation processor of the hints SPI does not handle record components. */
  private static final class Checked {
    final String text;
    final List<DeclarationChecks.Problem> problems;
    final List<DeclarationChecks.Opened> opened;

    Checked(
        String text,
        List<DeclarationChecks.Problem> problems,
        List<DeclarationChecks.Opened> opened) {
      this.text = text;
      this.problems = problems;
      this.opened = opened;
    }
  }

  private DeclarationHint() {}

  @TriggerTreeKind(Tree.Kind.ANNOTATION)
  public static List<ErrorDescription> run(HintContext ctx) {
    return describe(ctx.getInfo(), ctx.getPath());
  }

  static List<ErrorDescription> describe(CompilationInfo info, TreePath path) {
    if (!(path.getLeaf() instanceof AnnotationTree annotation)) {
      return List.of();
    }
    Element type = info.getTrees().getElement(new TreePath(path, annotation.getAnnotationType()));
    if (!(type instanceof TypeElement element)
        || !(element.getQualifiedName().contentEquals(GLASSBOX)
            || element.getQualifiedName().contentEquals(GLASSBOX_FOR))) {
      return List.of();
    }
    long start =
        info.getTrees()
            .getSourcePositions()
            .getStartPosition(info.getCompilationUnit(), annotation);
    List<ErrorDescription> result = new ArrayList<>();
    if (element.getQualifiedName().contentEquals(GLASSBOX) && !TestCode.isTestFile(info)) {
      // Like IntelliJ's gutter icon: the opened member's name says so.
      for (DeclarationChecks.Opened opened : opened(info)) {
        if (opened.start() > start && opened.start() < end(info, path)) {
          result.add(
              ErrorDescriptionFactory.createErrorDescription(
                  Severity.HINT,
                  opened.message(),
                  info.getFileObject(),
                  opened.start(),
                  opened.start() + opened.length()));
        }
      }
    }
    for (DeclarationChecks.Problem problem : problems(info)) {
      if (problem.start() == start) {
        result.add(
            ErrorDescriptionFactory.createErrorDescription(
                severity(problem.severity()),
                problem.message(),
                info.getFileObject(),
                problem.start(),
                problem.start() + problem.length()));
      }
    }
    return result;
  }

  /** The end of the declaration the annotation is on. */
  private static long end(CompilationInfo info, TreePath path) {
    TreePath declaration =
        path.getParentPath() == null ? path : path.getParentPath().getParentPath();
    return info.getTrees()
        .getSourcePositions()
        .getEndPosition(
            info.getCompilationUnit(),
            declaration == null ? path.getLeaf() : declaration.getLeaf());
  }

  private static List<DeclarationChecks.Problem> problems(CompilationInfo info) {
    return checked(info).problems;
  }

  private static List<DeclarationChecks.Opened> opened(CompilationInfo info) {
    return checked(info).opened;
  }

  private static Checked checked(CompilationInfo info) {
    String text = info.getText();
    String key = info.getFileObject().getPath();
    Checked checked = CHECKED.get(key);
    if (checked != null && checked.text.equals(text)) {
      return checked;
    }
    StandaloneProject project = new StandaloneProject(info.getFileObject());
    CompilationUnit unit = project.parseAnchor(info.getFileObject(), text);
    checked =
        new Checked(
            text,
            DeclarationChecks.check(unit, TestCode.isTestFile(info), project, Policy.defaults()),
            DeclarationChecks.opened(unit));
    CHECKED.put(key, checked);
    return checked;
  }

  private static Severity severity(com.macstab.glassbox.rules.Severity severity) {
    return switch (severity) {
      case ERROR -> Severity.ERROR;
      case WARN -> Severity.WARNING;
      default -> Severity.HINT;
    };
  }
}
