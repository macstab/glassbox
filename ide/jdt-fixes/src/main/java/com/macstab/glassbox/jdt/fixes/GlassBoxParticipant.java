/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.eclipse.core.runtime.IPath;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaModelMarker;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.compiler.CategorizedProblem;
import org.eclipse.jdt.core.compiler.CompilationParticipant;
import org.eclipse.jdt.core.compiler.ReconcileContext;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.CompilationUnit;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.Severity;

/**
 * Reports GlassBox's declaration problems while the user types, in Eclipse and in the Java language
 * server of VS Code, like the compiler's own problems: {@link DeclarationChecks} on the reconciled
 * unit, with the project's policy from {@code build/glassbox/policy.json} or {@code
 * target/glassbox/policy.json} once the build has written it.
 */
public final class GlassBoxParticipant extends CompilationParticipant {

  /** Creates the participant; JDT instantiates it. */
  public GlassBoxParticipant() {}

  @Override
  public boolean isActive(IJavaProject project) {
    return true;
  }

  @Override
  public void reconcile(ReconcileContext context) {
    try {
      ICompilationUnit unit = context.getWorkingCopy();
      String source = unit.getSource();
      // Cheap: most units have no GlassBox annotation at all.
      if (source == null || !source.contains("GlassBox")) {
        return;
      }
      CompilationUnit ast = context.getAST(AST.getJLSLatest());
      if (ast == null) {
        return;
      }
      boolean test = JavaModelProject.isTest(unit);
      List<DeclarationChecks.Problem> problems =
          new java.util.ArrayList<>(
              DeclarationChecks.check(
                  ast, test, new JavaModelProject(unit.getJavaProject()), policy(unit)));
      if (!test) {
        // Like IntelliJ's gutter icon: an info mark on every member @GlassBox opens.
        for (DeclarationChecks.Opened opened : DeclarationChecks.opened(ast)) {
          problems.add(
              new DeclarationChecks.Problem(
                  opened.start(), opened.length(), Severity.INFO, opened.message()));
        }
      }
      if (problems.isEmpty()) {
        return;
      }
      char[] file = unit.getPath().toString().toCharArray();
      context.putProblems(
          IJavaModelMarker.JAVA_MODEL_PROBLEM_MARKER,
          problems.stream()
              .map(problem -> new Problem(problem, ast.getLineNumber(problem.start()), file))
              .toArray(CategorizedProblem[]::new));
    } catch (JavaModelException | RuntimeException e) {
      // Never break reconciling: without the checks the build still reports the problems.
    }
  }

  /**
   * The GlassBox policy of a unit's project, as the build wrote it, or the defaults.
   *
   * @param unit the unit
   * @return the policy
   */
  public static Policy policy(ICompilationUnit unit) {
    IPath location = unit.getResource() == null ? null : unit.getResource().getLocation();

    if (location == null) {
      return Policy.defaults();
    }
    for (Path dir = location.toPath().getParent(); dir != null; dir = dir.getParent()) {
      for (String candidate :
          List.of("build/glassbox/policy.json", "target/glassbox/policy.json")) {
        Path policy = dir.resolve(candidate);
        if (Files.isRegularFile(policy)) {
          try {
            return PolicyJson.read(Files.readString(policy, StandardCharsets.UTF_8));
          } catch (IOException | IllegalArgumentException e) {
            return Policy.defaults();
          }
        }
      }
    }
    return Policy.defaults();
  }

  /** A GlassBox problem as JDT reports it. */
  private static final class Problem extends CategorizedProblem {
    private final DeclarationChecks.Problem problem;
    private final char[] file;
    private int start;
    private int end;
    private int line;

    Problem(DeclarationChecks.Problem problem, int line, char[] file) {
      this.problem = problem;
      this.file = file;
      this.start = problem.start();
      this.end = problem.start() + problem.length() - 1;
      this.line = line;
    }

    @Override
    public int getCategoryID() {
      return CAT_POTENTIAL_PROGRAMMING_PROBLEM;
    }

    @Override
    public String getMarkerType() {
      return IJavaModelMarker.JAVA_MODEL_PROBLEM_MARKER;
    }

    @Override
    public String[] getArguments() {
      return new String[0];
    }

    @Override
    public int getID() {
      return 0;
    }

    @Override
    public String getMessage() {
      return problem.message();
    }

    @Override
    public char[] getOriginatingFileName() {
      return file;
    }

    @Override
    public int getSourceEnd() {
      return end;
    }

    @Override
    public int getSourceLineNumber() {
      return line;
    }

    @Override
    public int getSourceStart() {
      return start;
    }

    @Override
    public boolean isError() {
      return problem.severity() == Severity.ERROR;
    }

    @Override
    public boolean isWarning() {
      return problem.severity() == Severity.WARN;
    }

    @Override
    public boolean isInfo() {
      return !isError() && !isWarning();
    }

    @Override
    public void setSourceEnd(int sourceEnd) {
      this.end = sourceEnd;
    }

    @Override
    public void setSourceLineNumber(int lineNumber) {
      this.line = lineNumber;
    }

    @Override
    public void setSourceStart(int sourceStart) {
      this.start = sourceStart;
    }
  }
}
