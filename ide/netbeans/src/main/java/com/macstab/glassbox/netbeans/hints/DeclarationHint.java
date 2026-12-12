/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import javax.lang.model.element.Element;
import javax.lang.model.element.TypeElement;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.editor.hints.ErrorDescription;
import org.netbeans.spi.editor.hints.ErrorDescriptionFactory;
import org.netbeans.spi.editor.hints.Fix;
import org.netbeans.spi.editor.hints.Severity;
import org.netbeans.spi.java.hints.Hint;
import org.netbeans.spi.java.hints.HintContext;
import org.netbeans.spi.java.hints.TriggerTreeKind;
import org.openide.filesystems.FileObject;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks;
import com.macstab.glassbox.rules.TestApi;
import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.SourcePositions;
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

  /**
   * The problems of the last text of each file, keyed by {@link FileObject} in a {@link
   * WeakHashMap} so a file nobody holds onto any more (closed, deleted, its project unloaded) can
   * be collected instead of staying here for the rest of the IDE session.
   */
  private static final Map<FileObject, Checked> CHECKED = new WeakHashMap<>();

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

  /**
   * Checks a {@code @GlassBox} or {@code @GlassBoxFor} annotation with the rules of the build.
   *
   * @param ctx the hint context, at an annotation
   * @return the problems the rules report for it
   */
  @TriggerTreeKind(Tree.Kind.ANNOTATION)
  public static List<ErrorDescription> run(HintContext ctx) {
    return describe(ctx.getInfo(), ctx.getPath());
  }

  /**
   * GB0212: a use of the test API in main code, at the name that refers to it.
   *
   * @param ctx the hint context, at a name
   * @return the problem the rules report for exactly this name
   */
  @TriggerTreeKind({Tree.Kind.IDENTIFIER, Tree.Kind.MEMBER_SELECT})
  public static List<ErrorDescription> testApi(HintContext ctx) {
    return describeTestApi(ctx.getInfo(), ctx.getPath());
  }

  static List<ErrorDescription> describeTestApi(CompilationInfo info, TreePath path) {
    // A cheap test first: every name of every file comes here, and only a file that mentions the
    // package can use it.
    if (!info.getText().contains(TestApi.PACKAGE) || TestCode.isTestFile(info.getFileObject())) {
      return List.of();
    }
    SourcePositions positions = info.getTrees().getSourcePositions();
    long start = positions.getStartPosition(info.getCompilationUnit(), path.getLeaf());
    long length = positions.getEndPosition(info.getCompilationUnit(), path.getLeaf()) - start;
    List<ErrorDescription> result = new ArrayList<>();
    for (DeclarationChecks.Problem problem : problems(info)) {
      if (problem.message().startsWith("[GB0212]")
          && problem.start() == start
          && problem.length() == length) {
        result.add(
            ErrorDescriptionFactory.createErrorDescription(
                severity(problem.severity()),
                problem.message(),
                List.of(),
                info.getFileObject(),
                problem.start(),
                problem.start() + problem.length()));
      }
    }
    return result;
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
    List<Fix> addMissing = null;
    for (DeclarationChecks.Problem problem : problems(info)) {
      if (problem.start() == start) {
        List<Fix> fixes = List.of();
        if (problem.message().startsWith("[GB0110]")
            || problem.message().startsWith("[GB0112]")
            || problem.message().startsWith("[GB0113]")) {
          if (addMissing == null) {
            addMissing = addMissing(info, path);
          }
          fixes = addMissing;
        } else if (problem.message().startsWith("[GB0108]")) {
          fixes = addAudit(info, path);
        }
        result.add(
            ErrorDescriptionFactory.createErrorDescription(
                severity(problem.severity()),
                problem.message(),
                fixes,
                info.getFileObject(),
                problem.start(),
                problem.start() + problem.length()));
      }
    }
    return result;
  }

  /** The fix for a missing reason or a missing attribute the policy requires, if it applies. */
  private static List<Fix> addMissing(CompilationInfo info, TreePath path) {
    AddMissingAttributes.Edit edit =
        AddMissingAttributes.compute(info, path, TestCode.policy(info.getFileObject()));
    return edit == null
        ? List.of()
        : List.of(new AddMissingAttributes(info.getFileObject(), info.getText(), edit));
  }

  /**
   * The fix for a missing audit the policy requires: only where the element has none, an incomplete
   * one is completed by hand.
   */
  private static List<Fix> addAudit(CompilationInfo info, TreePath annotation) {
    TreePath declaration = annotation.getParentPath().getParentPath();
    return AddAudit.applies(info, declaration)
        ? List.of(new LazyAuditFix(info, declaration).toEditorFix())
        : List.of();
  }

  private static List<DeclarationChecks.Problem> problems(CompilationInfo info) {
    return checked(info).problems;
  }

  static List<DeclarationChecks.Opened> opened(CompilationInfo info) {
    return checked(info).opened;
  }

  private static Checked checked(CompilationInfo info) {
    return checked(info.getFileObject(), info.getText());
  }

  /** For tests: the same lookup, without needing a {@link CompilationInfo}. */
  static synchronized Checked checked(FileObject file, String text) {
    Checked checked = CHECKED.get(file);
    if (checked != null && checked.text.equals(text)) {
      return checked;
    }
    StandaloneProject project = new StandaloneProject(file);
    CompilationUnit unit = project.parseAnchor(file, text);
    checked =
        new Checked(
            text,
            DeclarationChecks.check(
                unit, TestCode.isTestFile(file), project, TestCode.policy(file)),
            DeclarationChecks.opened(unit));
    CHECKED.put(file, checked);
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
