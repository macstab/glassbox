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
import com.macstab.glassbox.jdt.fixes.ReflectionUsages;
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

  /**
   * The project and parsed unit of the last text of a few recent files, shared by every trigger of
   * one hint pass over a file, so ECJ parses it at most once. Bounded, and it drops the entries of
   * deleted files: the parse holds the whole compiler environment and, through the project, the
   * file itself.
   */
  private static final FileCache<Parsed> PARSED = new FileCache<>(4);

  /** For tests: how many times {@link #parsed} actually reparsed (a cache miss). */
  static int parseCount;

  /** For tests: runs inside the lock of one parse, to hold a computation there. */
  static volatile Runnable insideLock = () -> {};

  /** Not a record: the annotation processor of the hints SPI does not handle record components. */
  private static final class Parsed {
    final StandaloneProject project;
    final CompilationUnit unit;

    Parsed(StandaloneProject project, CompilationUnit unit) {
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
    if (!(path.getLeaf() instanceof MethodInvocationTree call)) {
      return null;
    }
    String name = methodName(call);
    if (name == null || !maybeReflective(name)) {
      return null;
    }
    String source = info.getText();
    // A file that names none of the shapes the rewrite recognizes skips the Eclipse compiler.
    if (!ReflectionUsages.mayContain(source) || !GlassBoxProject.inTests(info)) {
      return null;
    }
    var positions = info.getTrees().getSourcePositions();
    int offset = (int) positions.getStartPosition(info.getCompilationUnit(), call);
    if (offset < 0) {
      return null;
    }

    var file = info.getFileObject();
    Parsed parsed = parsed(file, source);
    // The parse is shared between triggers, the sessions and edits of a fix are not. A rewrite
    // still creates its new nodes in the shared AST, which is not thread-safe, so the
    // computations of one parse take turns.
    synchronized (parsed) {
      insideLock.run();
      StandaloneProject project = parsed.project.fork();
      List<GlassBoxFixes.Fix> fixes =
          GlassBoxFixes.forReflection(parsed.unit, source, offset, project);
      if (fixes.isEmpty()) {
        return null;
      }
      GlassBoxFixes.Fix fix = fixes.get(0);
      var newTexts = project.apply(fix);
      // Not reached today: jdt-fixes always returns a text for the file its fix edits; kept so a
      // change in that module makes the hint do nothing instead of throwing.
      return newTexts.isEmpty()
          ? null
          : new HintResult(
              fix.label(), newTexts, fix.placeholders().isEmpty() ? -1 : fix.placeholders().get(0));
    }
  }

  /**
   * The project and parse of {@code source}, reused for {@code file} while its text does not
   * change. Each computation works on its own {@link StandaloneProject#fork}.
   */
  private static synchronized Parsed parsed(FileObject file, String source) {
    Parsed cached = PARSED.get(file, source);
    if (cached != null) {
      return cached;
    }
    StandaloneProject project = new StandaloneProject(file);
    CompilationUnit unit = project.parseAnchor(file, source);
    Parsed fresh = new Parsed(project, unit);
    PARSED.put(file, source, fresh);
    parseCount++;
    return fresh;
  }

  /** For tests: whether the parse of a file is cached. */
  static boolean cached(FileObject file) {
    return PARSED.contains(file);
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
