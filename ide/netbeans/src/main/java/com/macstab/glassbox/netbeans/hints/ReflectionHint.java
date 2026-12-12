/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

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
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;

/**
 * Offers to replace reflective access to private members in test code with plain Java, opening the
 * target with {@code @GlassBox} or {@code @GlassBoxFor}: the same recognized shapes as the Eclipse
 * and VS Code plugins (Spring's {@code ReflectionTestUtils}, commons-lang3, {@code Whitebox}, and
 * the JDK {@code getDeclaredField}/{@code setAccessible} pattern), from {@code glassbox-jdt-fixes}.
 */
@Hint(
    displayName = "Reflection can be plain Java with GlassBox",
    description = "Reflection can be plain Java with GlassBox",
    category = "glassbox")
public final class ReflectionHint {

  // The same markers the VS Code plugin tests the whole document against (ide/vscode/fixes.js,
  // the REFLECTION regex): cheaper than a per-call name check, and lets a file with none of these
  // skip the Eclipse compiler entirely.
  private static final Pattern REFLECTION_MARKERS =
      Pattern.compile(
          "getDeclared(Field|Method|Constructor)|setAccessible|ReflectionTestUtils|Whitebox"
              + "|FieldUtils|MethodUtils|getField\\(|invokeMethod|setInternalState"
              + "|getInternalState");

  /**
   * The project and parsed unit of the last text of a file, shared by every trigger of one hint
   * pass over that file, so ECJ parses it at most once.
   */
  private static final Map<FileObject, Parsed> PARSED = new WeakHashMap<>();

  /** For tests: how many times {@link #parsed} actually reparsed (a cache miss). */
  static int parseCount;

  /** Not a record: the annotation processor of the hints SPI does not handle record components. */
  private static final class Parsed {
    final String text;
    final StandaloneProject project;
    final CompilationUnit unit;

    Parsed(String text, StandaloneProject project, CompilationUnit unit) {
      this.text = text;
      this.project = project;
      this.unit = unit;
    }
  }

  private ReflectionHint() {}

  /**
   * Offers the rewrite of reflective access in test code into plain Java.
   *
   * @param ctx the hint context, at a method invocation
   * @return the hint with its fix, or {@code null} if the call is not reflection GlassBox replaces
   */
  @TriggerTreeKind(Tree.Kind.METHOD_INVOCATION)
  public static ErrorDescription run(HintContext ctx) {
    HintResult result = compute(ctx.getInfo(), ctx.getPath());
    if (result == null) {
      return null;
    }
    Fix editorFix =
        new LazyReflectionFix(ctx.getInfo(), ctx.getPath(), result.label()).toEditorFix();
    return ErrorDescriptionFactory.forTree(ctx, ctx.getPath(), result.label(), editorFix);
  }

  /**
   * The detection and the fix computation, without anything that needs a {@link HintContext}: a
   * test can call this directly, with a {@link CompilationInfo} and {@link TreePath} from a real
   * {@code JavaSource}, to then run the resulting fix for real. Always runs on the current text of
   * {@code info}, so a fix applied later (see {@link LazyReflectionFix}) never overwrites edits
   * made since the hint was shown.
   *
   * @param info the parsed test file
   * @param path a method invocation to check
   * @return the fix, or {@code null} if nothing applies here
   */
  static HintResult compute(CompilationInfo info, TreePath path) {
    if (!TestCode.isTestFile(info)) {
      return null;
    }
    if (!(path.getLeaf() instanceof MethodInvocationTree call)) {
      return null;
    }
    String name = methodName(call);
    if (name == null || !maybeReflective(name)) {
      return null;
    }
    String source = info.getText();
    if (!REFLECTION_MARKERS.matcher(source).find()) {
      return null;
    }
    var positions = info.getTrees().getSourcePositions();
    int offset = (int) positions.getStartPosition(info.getCompilationUnit(), call);
    if (offset < 0) {
      return null;
    }

    var file = info.getFileObject();
    Parsed parsed = parsed(file, source);
    List<GlassBoxFixes.Fix> fixes =
        GlassBoxFixes.forReflection(parsed.unit, source, offset, parsed.project);
    if (fixes.isEmpty()) {
      return null;
    }
    GlassBoxFixes.Fix fix = fixes.get(0);
    var newTexts = parsed.project.apply(fix);
    return newTexts.isEmpty()
        ? null
        : new HintResult(
            fix.label(), newTexts, fix.placeholders().isEmpty() ? -1 : fix.placeholders().get(0));
  }

  /**
   * The project and parse of {@code source}, reused for {@code file} while its text does not
   * change.
   */
  private static synchronized Parsed parsed(FileObject file, String source) {
    Parsed cached = PARSED.get(file);
    if (cached != null && cached.text.equals(source)) {
      return cached;
    }
    StandaloneProject project = new StandaloneProject(file);
    CompilationUnit unit = project.parseAnchor(file, source);
    Parsed fresh = new Parsed(source, project, unit);
    PARSED.put(file, fresh);
    parseCount++;
    return fresh;
  }

  private static String methodName(MethodInvocationTree call) {
    Tree select = call.getMethodSelect();
    if (select instanceof MemberSelectTree memberSelect) {
      return memberSelect.getIdentifier().toString();
    }
    return select.toString();
  }

  /** A cheap filter on the method name, before parsing the file with the Eclipse compiler. */
  private static boolean maybeReflective(String name) {
    return switch (name) {
      case "setField",
          "getField",
          "invokeMethod",
          "readField",
          "readDeclaredField",
          "readStaticField",
          "readDeclaredStaticField",
          "writeField",
          "writeDeclaredField",
          "writeStaticField",
          "writeDeclaredStaticField",
          "invokeConstructor",
          "setInternalState",
          "getInternalState",
          "getDeclaredField",
          "getDeclaredMethod",
          "getMethod",
          "getDeclaredConstructor",
          "getConstructor",
          "forName",
          "newInstance",
          "setAccessible",
          "trySetAccessible",
          "getEnumConstants",
          "getClass" ->
          true;
      default -> name.startsWith("invoke") || name.startsWith("get") || name.startsWith("set");
    };
  }
}
