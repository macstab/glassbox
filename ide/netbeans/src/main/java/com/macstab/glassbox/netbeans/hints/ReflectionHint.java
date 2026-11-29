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

  private ReflectionHint() {}

  @TriggerTreeKind(Tree.Kind.METHOD_INVOCATION)
  public static ErrorDescription run(HintContext ctx) {
    HintResult result = compute(ctx.getInfo(), ctx.getPath());
    if (result == null) {
      return null;
    }
    Fix editorFix =
        new ApplyFileEditsFix(ctx.getInfo(), ctx.getPath(), result.newTexts(), result.label())
            .toEditorFix();
    return ErrorDescriptionFactory.forTree(ctx, ctx.getPath(), result.label(), editorFix);
  }

  /**
   * The detection and the fix computation, without anything that needs a {@link HintContext}: a
   * test can call this directly, with a {@link CompilationInfo} and {@link TreePath} from a real
   * {@code JavaSource}, to then run the resulting fix for real.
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
    var positions = info.getTrees().getSourcePositions();
    int offset = (int) positions.getStartPosition(info.getCompilationUnit(), call);
    if (offset < 0) {
      return null;
    }

    var file = info.getFileObject();
    String source = info.getText();
    StandaloneProject project = new StandaloneProject(file);
    CompilationUnit unit = project.parseAnchor(file, source);
    List<GlassBoxFixes.Fix> fixes = GlassBoxFixes.forReflection(unit, source, offset, project);
    if (fixes.isEmpty()) {
      return null;
    }
    GlassBoxFixes.Fix fix = fixes.get(0);
    var newTexts = project.apply(fix);
    return newTexts.isEmpty() ? null : new HintResult(fix.label(), newTexts);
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
