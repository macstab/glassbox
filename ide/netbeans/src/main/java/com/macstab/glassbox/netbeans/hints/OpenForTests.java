/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.List;

import org.eclipse.jdt.core.dom.CompilationUnit;
import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.spi.editor.hints.ErrorDescription;
import org.netbeans.spi.editor.hints.Fix;
import org.netbeans.spi.java.hints.ErrorDescriptionFactory;
import org.netbeans.spi.java.hints.Hint;
import org.netbeans.spi.java.hints.HintContext;
import org.netbeans.spi.java.hints.TriggerTreeKind;
import org.openide.filesystems.FileObject;

import com.macstab.glassbox.jdt.fixes.GlassBoxFixes;
import com.macstab.glassbox.jdt.fixes.Openers;
import com.macstab.glassbox.rules.OpeningSuggestions;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;

/**
 * Offers to open a private member or type for tests: {@code @GlassBox} on its declaration when it
 * is in the project's main sources, {@code @GlassBoxFor} on the test class when it is a library
 * class. Only in test code, and only where javac already reports the access as an error (the exact
 * condition under which a real quick fix on the error would apply) — the fix itself comes from
 * {@code glassbox-jdt-fixes}, the same engine as the Eclipse and VS Code plugins.
 */
@Hint(
    displayName = "Open for tests with GlassBox",
    description = "Open for tests with GlassBox",
    category = "glassbox")
public final class OpenForTests {

  private static final String GLASSBOX = "com.macstab.glassbox.GlassBox";

  private OpenForTests() {}

  /** Whether {@code element} already carries {@code @GlassBox} directly. */
  private static boolean hasGlassBox(javax.lang.model.element.Element element) {
    for (javax.lang.model.element.AnnotationMirror mirror : element.getAnnotationMirrors()) {
      if (mirror.getAnnotationType().asElement()
              instanceof javax.lang.model.element.TypeElement type
          && GLASSBOX.equals(type.getQualifiedName().toString())) {
        return true;
      }
    }
    return false;
  }

  /**
   * Offers the fixes that open an element for tests, at an access error of test code.
   *
   * @param ctx the hint context, at an identifier, member select or {@code new} expression
   * @return the error with its fixes, or {@code null} if nothing applies here
   */
  @TriggerTreeKind({
    Tree.Kind.IDENTIFIER,
    Tree.Kind.MEMBER_SELECT,
    Tree.Kind.NEW_CLASS,
  })
  public static ErrorDescription run(HintContext ctx) {
    // Cheap: the label comes from javac's element; the fix itself is computed when it is applied.
    List<String> labels = labels(ctx.getInfo(), ctx.getPath());
    if (labels.isEmpty()) {
      return null;
    }
    Fix[] fixes = new Fix[labels.size()];
    for (int i = 0; i < fixes.length; i++) {
      fixes[i] = new LazyOpenFix(ctx.getInfo(), ctx.getPath(), labels.get(i), i).toEditorFix();
    }
    return ErrorDescriptionFactory.forTree(ctx, ctx.getPath(), labels.get(0), fixes);
  }

  /**
   * The labels of the fixes for an access error, in the order of the fix engine: for main code
   * {@code @GlassBox} for all tests and only for this test class, for a library
   * {@code @GlassBoxFor}; empty if there is no fix.
   */
  static List<String> labels(CompilationInfo info, TreePath path) {
    String label = label(info, path);
    if (label == null) {
      return List.of();
    }
    String testClass = testClassName(path);
    String suffix = " for tests with @GlassBox";
    if (!label.endsWith(suffix) || testClass == null) {
      return List.of(label);
    }
    String name = label.substring("Open ".length(), label.length() - suffix.length());
    return List.of(label, OpeningSuggestions.openOnlyForTest(name, testClass));
  }

  /** The simple name of the top-level class around {@code path}: the test class. */
  private static String testClassName(TreePath path) {
    String name = null;
    for (TreePath current = path; current != null; current = current.getParentPath()) {
      if (current.getLeaf() instanceof com.sun.source.tree.ClassTree type
          && current.getParentPath() != null
          && current.getParentPath().getLeaf() instanceof com.sun.source.tree.CompilationUnitTree) {
        name = type.getSimpleName().toString();
      }
    }
    return name;
  }

  /**
   * The label of the fix for an access error at a place of test code, from javac's element alone,
   * with the same decision and wording as the fix engine ({@code Openers.way}, {@code
   * GlassBoxFixes.describe}); {@code null} if there is no fix.
   */
  static String label(CompilationInfo info, TreePath path) {
    if (isInsideNewClassType(path)) {
      return null;
    }
    var positions = info.getTrees().getSourcePositions();
    long start = positions.getStartPosition(info.getCompilationUnit(), path.getLeaf());
    long end = positions.getEndPosition(info.getCompilationUnit(), path.getLeaf());
    // The access error first: the project check looks at class paths and policy files.
    if (start < 0
        || end < 0
        || !AccessErrors.at(info, path, start, end)
        || !GlassBoxProject.inTests(info)) {
      return null;
    }
    javax.lang.model.element.Element target = info.getTrees().getElement(path);
    javax.lang.model.element.TypeElement owner;
    boolean constructor;
    if (path.getLeaf() instanceof NewClassTree newClass) {
      // javac answers an inaccessible constructor with an error symbol: the type names the owner.
      constructor = true;
      owner =
          info.getTrees().getElement(new TreePath(path, newClass.getIdentifier()))
                  instanceof javax.lang.model.element.TypeElement type
              ? type
              : null;
    } else {
      if (target == null) {
        return null;
      }
      constructor = target.getKind() == javax.lang.model.element.ElementKind.CONSTRUCTOR;
      owner =
          target instanceof javax.lang.model.element.TypeElement type
              ? type
              : enclosingType(target);
    }
    if (owner == null) {
      return null;
    }
    String qualified = owner.getQualifiedName().toString();
    if (qualified.startsWith("java.")
        || qualified.startsWith("javax.")
        || qualified.startsWith("jdk.")) {
      return null;
    }
    if (constructor && owner.getKind() == javax.lang.model.element.ElementKind.ENUM) {
      return null;
    }
    javax.lang.model.element.TypeElement topLevel = owner;
    while (enclosingType(topLevel) != null) {
      topLevel = enclosingType(topLevel);
    }
    StandaloneProject project = new StandaloneProject(info.getFileObject());
    FileObject declaring = project.declaringFile(topLevel.getQualifiedName().toString());
    Openers.Origin origin =
        declaring == null ? Openers.Origin.LIBRARY : project.originOf(declaring);
    if (origin == Openers.Origin.TEST_SOURCE) {
      return null; // test sources: nothing to open
    }
    // A sibling module without GlassBox counts as a library: the fix writes @GlassBoxFor.
    boolean main = origin == Openers.Origin.MAIN_SOURCE;
    // Same precondition as Openers.openWithGlassBox: already opened, directly or through its
    // type, nothing to offer (the fix engine would silently do nothing on this one).
    if (main && ((target != null && hasGlassBox(target)) || hasGlassBox(owner))) {
      return null;
    }
    String name;
    if (constructor) {
      name = "'" + owner.getSimpleName() + "." + owner.getSimpleName() + "()'";
    } else if (target instanceof javax.lang.model.element.TypeElement) {
      name = "'" + owner.getSimpleName() + "'";
    } else {
      boolean executable = target instanceof javax.lang.model.element.ExecutableElement;
      name =
          "'"
              + owner.getSimpleName()
              + "."
              + target.getSimpleName()
              + (executable ? "()" : "")
              + "'";
    }
    return main
        ? OpeningSuggestions.openForTests(name)
        : OpeningSuggestions.openForThisTestClass(name);
  }

  private static javax.lang.model.element.TypeElement enclosingType(
      javax.lang.model.element.Element element) {
    for (javax.lang.model.element.Element e = element.getEnclosingElement();
        e != null;
        e = e.getEnclosingElement()) {
      if (e instanceof javax.lang.model.element.TypeElement type) {
        return type;
      }
      if (e instanceof javax.lang.model.element.PackageElement) {
        return null;
      }
    }
    return null;
  }

  /**
   * The detection and the fix computation, without anything that needs a {@link HintContext}: a
   * test can call this directly, with a {@link CompilationInfo} and {@link TreePath} from a real
   * {@code JavaSource}, to then run the resulting fix for real.
   *
   * @param info the parsed test file
   * @param path the identifier, member select or {@code new} expression to check
   * @return the fix, or {@code null} if nothing applies here
   */
  static HintResult compute(CompilationInfo info, TreePath path) {
    return compute(info, path, 0);
  }

  /**
   * As {@link #compute(CompilationInfo, TreePath)}, for the fix at {@code index} of {@link
   * #labels}.
   */
  static HintResult compute(CompilationInfo info, TreePath path, int index) {
    Tree leaf = path.getLeaf();
    if (isInsideNewClassType(path)) {
      // The NEW_CLASS trigger on the enclosing "new X(...)" already covers this span.
      return null;
    }
    var positions = info.getTrees().getSourcePositions();
    var compilationUnit = info.getCompilationUnit();
    long start = positions.getStartPosition(compilationUnit, leaf);
    long end = positions.getEndPosition(compilationUnit, leaf);
    if (start < 0
        || end < 0
        || !AccessErrors.at(info, path, start, end)
        || !GlassBoxProject.inTests(info)) {
      return null;
    }
    // GlassBoxFixes.forAccessError expects a point inside the member's (or type's) own name, not
    // the whole qualified expression; for "new X(...)" that is inside the type name specifically.
    int pointOffset;
    if (leaf instanceof NewClassTree newClass) {
      Tree identifier = newClass.getIdentifier();
      long idStart = positions.getStartPosition(compilationUnit, identifier);
      long idEnd = positions.getEndPosition(compilationUnit, identifier);
      pointOffset = (int) (idEnd > idStart ? idEnd - 1 : idStart);
    } else {
      pointOffset = (int) (end > start ? end - 1 : start);
    }

    FileObject file = info.getFileObject();
    String source = info.getText();
    StandaloneProject project = new StandaloneProject(file);
    CompilationUnit unit = project.parseAnchor(file, source);
    List<GlassBoxFixes.Fix> fixes =
        GlassBoxFixes.forAccessError(unit, source, pointOffset, 0, project);
    if (fixes.size() <= index) {
      return null;
    }
    GlassBoxFixes.Fix fix = fixes.get(index);
    var newTexts = project.apply(fix);
    // Not reached today: jdt-fixes always returns a text for the file its fix edits; kept so a
    // change in that module makes the hint do nothing instead of throwing.
    return newTexts.isEmpty()
        ? null
        : new HintResult(
            fix.label(), newTexts, fix.placeholders().isEmpty() ? -1 : fix.placeholders().get(0));
  }

  /** Whether this node is the type name of a {@code new X(...)}, already handled by NEW_CLASS. */
  private static boolean isInsideNewClassType(TreePath path) {
    TreePath parentPath = path.getParentPath();
    return parentPath != null
        && parentPath.getLeaf() instanceof NewClassTree newClass
        && newClass.getIdentifier() == path.getLeaf();
  }
}
