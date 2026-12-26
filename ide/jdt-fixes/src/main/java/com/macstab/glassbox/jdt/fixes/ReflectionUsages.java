/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragment;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.IVariableBinding;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.eclipse.jdt.core.dom.SimpleName;
import org.jspecify.annotations.Nullable;

/**
 * The reflective access of test code that {@link GlassBoxFixes#forReflection} turns into plain
 * Java, for the "find reflection usages" entry of the IDEs: the same places IntelliJ's inspection
 * reports, each one where the fix applies.
 */
public final class ReflectionUsages {

  /**
   * One reflective access.
   *
   * @param offset where the call starts
   * @param length the length of the call
   * @param message what the IDE shows
   */
  public record Usage(int offset, int length, String message) {}

  // Every shape ReflectionRewriter recognizes names one of these in the source (an import counts):
  // a unit without any of them has nothing to list and needs no parse with bindings.
  private static final Pattern NAMES =
      Pattern.compile(
          "ReflectionTestUtils|FieldUtils|MethodUtils|ConstructorUtils|Whitebox"
              + "|getDeclared|getField|getMethod|getConstructor|forName");

  private static final String MESSAGE_START = "Reflective access to ";
  private static final String MESSAGE_END =
      "; GlassBox turns it into plain Java that the compiler checks";

  private ReflectionUsages() {}

  /**
   * The label of the rewrite a usage's message stands for, without computing the rewrite: for a
   * marker menu that must be cheap, and finds the rewrite only when it is chosen.
   *
   * @param message the message of a {@link Usage}
   * @return the label {@link GlassBoxFixes#forReflection} gives the rewrite, {@code null} if the
   *     message is none of a usage
   */
  public static @Nullable String label(String message) {
    return message.startsWith(MESSAGE_START) && message.endsWith(MESSAGE_END)
        ? GlassBoxFixes.reflectionLabel(
            message.substring(MESSAGE_START.length(), message.length() - MESSAGE_END.length()))
        : null;
  }

  /**
   * Tells whether a source may hold reflective access the rewrite replaces.
   *
   * @param source the source text
   * @return {@code false} if it certainly holds none
   */
  public static boolean mayContain(String source) {
    return NAMES.matcher(source).find();
  }

  /**
   * The reflective access of a test unit the rewrite replaces, in source order. The JDK pattern is
   * listed once, at the lookup; its uses through the local variable belong to it.
   *
   * @param unit the test unit, parsed with bindings
   * @param source its source text
   * @param types finds types by name, for {@code Class.forName}
   * @return the usages
   */
  public static List<Usage> in(
      CompilationUnit unit, String source, ReflectionRewriter.Types types) {
    ReflectionRewriter rewriter = new ReflectionRewriter(new Session(unit, source), types);
    List<Usage> usages = new ArrayList<>();
    // A Class looked up by name into a local is rewritten together with every use of the local,
    // and each use finds that same rewrite again: it is listed once, at the lookup.
    Set<ASTNode> anchors = new HashSet<>();
    unit.accept(
        new ASTVisitor() {
          @Override
          public boolean visit(MethodInvocation call) {
            if (call.getExpression() instanceof SimpleName name
                && name.resolveBinding() instanceof IVariableBinding variable
                && !variable.isField()
                && !variable.isParameter()
                && isHandle(variable)) {
              return true;
            }
            ReflectionRewriter.Rewrite rewrite = rewriter.find(call);
            if (rewrite != null && anchors.add(rewrite.anchor())) {
              usages.add(
                  new Usage(
                      call.getStartPosition(),
                      call.getLength(),
                      MESSAGE_START
                          + GlassBoxFixes.describe(rewrite.targets().get(0))
                          + MESSAGE_END));
            }
            return true;
          }
        });
    return usages;
  }

  /** A local that holds a looked-up Field, Method or Constructor, not a Class that looks one up. */
  private static boolean isHandle(IVariableBinding variable) {
    String type = variable.getType().getErasure().getQualifiedName();
    return ReflectionRewriter.HANDLES.contains(type) && !type.equals("java.lang.Class");
  }

  /**
   * The test units of a project's own source folders.
   *
   * @param project the project
   * @return its test units
   * @throws JavaModelException if the Java model cannot read the project
   */
  public static List<ICompilationUnit> testUnits(IJavaProject project) throws JavaModelException {
    List<ICompilationUnit> units = new ArrayList<>();
    for (IPackageFragmentRoot root : project.getPackageFragmentRoots()) {
      if (root.getKind() != IPackageFragmentRoot.K_SOURCE
          || root.getRawClasspathEntry().getEntryKind() != IClasspathEntry.CPE_SOURCE) {
        continue;
      }
      for (IJavaElement child : root.getChildren()) {
        if (child instanceof IPackageFragment fragment) {
          for (ICompilationUnit unit : fragment.getCompilationUnits()) {
            if (JavaModelProject.isTest(unit)) {
              units.add(unit);
            }
          }
        }
      }
    }
    return units;
  }
}
