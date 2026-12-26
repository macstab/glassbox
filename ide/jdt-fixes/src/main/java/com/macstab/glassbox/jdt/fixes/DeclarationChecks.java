/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.dom.ASTNode;
import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.AbstractTypeDeclaration;
import org.eclipse.jdt.core.dom.Annotation;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.EnumConstantDeclaration;
import org.eclipse.jdt.core.dom.FieldDeclaration;
import org.eclipse.jdt.core.dom.IAnnotationBinding;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.eclipse.jdt.core.dom.ImportDeclaration;
import org.eclipse.jdt.core.dom.MarkerAnnotation;
import org.eclipse.jdt.core.dom.MethodDeclaration;
import org.eclipse.jdt.core.dom.Name;
import org.eclipse.jdt.core.dom.NormalAnnotation;
import org.eclipse.jdt.core.dom.QualifiedName;
import org.eclipse.jdt.core.dom.RecordDeclaration;
import org.eclipse.jdt.core.dom.SimpleName;
import org.eclipse.jdt.core.dom.SingleMemberAnnotation;
import org.eclipse.jdt.core.dom.SingleVariableDeclaration;
import org.eclipse.jdt.core.dom.VariableDeclarationFragment;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.DeclarationValidator;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.GlassBoxSpec;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.TestApi;

/**
 * The declaration checks of the build, on the Eclipse DOM, for the editors: finds the
 * {@code @GlassBox} and {@code @GlassBoxFor} annotations of a unit and dispatches each to {@link
 * AnnotationChecks}, which carries the rule engine's checks and the {@code @GlassBoxFor} checks of
 * its own ({@code GB0203}, {@code GB0204}, {@code GB0205}, {@code GB0207}) and {@code GB0212}. Same
 * rules and messages as the IntelliJ plugin and the javac plugin.
 */
public final class DeclarationChecks {

  /**
   * A problem at a place of the unit.
   *
   * @param start the offset of the annotation
   * @param length its length
   * @param severity error, warning or info
   * @param message the message, with the rule id in brackets
   */
  public record Problem(int start, int length, Severity severity, String message) {}

  /**
   * A member or type opened by {@code @GlassBox} on itself, marked like IntelliJ's gutter icon.
   *
   * @param start the offset of its name
   * @param length the length of its name
   * @param message {@code Opened for tests by @GlassBox}, with the reason if there is one
   */
  public record Opened(int start, int length, String message) {}

  static final String GLASSBOX = "com.macstab.glassbox.GlassBox";
  static final String GLASSBOX_FOR = "com.macstab.glassbox.api.GlassBoxFor";

  private DeclarationChecks() {}

  /**
   * Tells cheaply, before a unit is parsed, whether it can have anything to check: a GlassBox
   * annotation names {@code GlassBox}; main code that uses the test API ({@code GB0212}) names its
   * package in an import or a qualified name, not necessarily the word {@code GlassBox}.
   *
   * @param source the source of the unit
   * @return {@code false} if {@link #check} cannot find a problem in it
   */
  public static boolean concerns(String source) {
    return source.contains("GlassBox") || source.contains(TestApi.PACKAGE);
  }

  /**
   * Checks the GlassBox declarations of a unit.
   *
   * @param unit the unit, parsed with bindings
   * @param test whether the unit is test code
   * @param types finds types by their binary name, for {@code typeName}
   * @param policy the project's GlassBox policy
   * @return the problems, in source order
   */
  public static List<Problem> check(
      CompilationUnit unit, boolean test, ReflectionRewriter.Types types, Policy policy) {
    List<Problem> problems = new ArrayList<>();
    unit.accept(
        new ASTVisitor() {
          @Override
          public void endVisit(NormalAnnotation node) {
            checkAnnotation(node);
          }

          @Override
          public void endVisit(MarkerAnnotation node) {
            checkAnnotation(node);
          }

          @Override
          public void endVisit(SingleMemberAnnotation node) {
            checkAnnotation(node);
          }

          private void checkAnnotation(Annotation annotation) {
            IAnnotationBinding binding = annotation.resolveAnnotationBinding();
            // The null cases are not reached today: JDT recovers a binding and a type even for an
            // unresolved annotation; kept so an IDE change skips it instead of throwing.
            if (binding == null || binding.getAnnotationType() == null) {
              return;
            }
            String name = binding.getAnnotationType().getQualifiedName();
            if (GLASSBOX.equals(name) && !test) {
              AnnotationChecks.glassBox(annotation, binding, policy, problems);
            } else if (GLASSBOX_FOR.equals(name) && test) {
              AnnotationChecks.glassBoxFor(annotation, binding, types, policy, problems);
            }
          }

          @Override
          public boolean visit(ImportDeclaration node) {
            return false;
          }

          @Override
          public boolean visit(QualifiedName node) {
            // As the compiler plugin: a qualified name that is a test API type counts once.
            return test || !testApiType(node);
          }

          @Override
          public boolean visit(SimpleName node) {
            if (!test) {
              testApiType(node);
            }
            return true;
          }

          /** GB0212: reports a name of a test API type in main code; {@code true} if it is one. */
          private boolean testApiType(Name name) {
            if (!(name.resolveBinding() instanceof ITypeBinding type)) {
              return false;
            }
            String qualifiedName = type.getTypeDeclaration().getQualifiedName();
            if (!TestApi.isTestApi(qualifiedName)) {
              return false;
            }
            Severity severity = policy.severityOf(RuleId.GB0212);
            if (severity != Severity.NONE) {
              problems.add(
                  new Problem(
                      name.getStartPosition(),
                      name.getLength(),
                      severity,
                      TestApi.format(qualifiedName)));
            }
            return true;
          }
        });
    problems.sort(Comparator.comparingInt(Problem::start));
    return problems;
  }

  /**
   * The members and types of a unit that carry {@code @GlassBox} themselves.
   *
   * @param unit the unit, parsed with bindings
   * @return their names and messages, in source order
   */
  public static List<Opened> opened(CompilationUnit unit) {
    List<Opened> result = new ArrayList<>();
    unit.accept(
        new ASTVisitor() {
          @Override
          public void endVisit(NormalAnnotation node) {
            mark(node);
          }

          @Override
          public void endVisit(MarkerAnnotation node) {
            mark(node);
          }

          @Override
          public void endVisit(SingleMemberAnnotation node) {
            mark(node);
          }

          private void mark(Annotation annotation) {
            IAnnotationBinding binding = annotation.resolveAnnotationBinding();
            if (binding == null
                || binding.getAnnotationType() == null
                || !GLASSBOX.equals(binding.getAnnotationType().getQualifiedName())) {
              return;
            }
            ASTNode name = name(annotation.getParent());
            // Not reached today: a declaration without a name has no binding either, so its
            // annotation is skipped above; kept so it is skipped here too instead of throwing.
            if (name == null) {
              return;
            }
            Map<String, Object> values = AnnotationChecks.values(binding);
            IBinding annotated = AnnotationChecks.annotated(annotation);
            ElementInfo element = annotated == null ? null : AnnotationChecks.describe(annotated);
            // Only what the build opens: an invalid declaration gets its problem, not a mark.
            if (values == null
                || element == null
                || !DeclarationValidator.validate(
                    element,
                    GlassBoxSpec.parse(values, element, new Diagnostics(Policy.defaults())),
                    new Diagnostics(Policy.defaults()))) {
              return;
            }
            String reason =
                values.get("value") instanceof String text && !text.isBlank() ? ": " + text : "";
            result.add(
                new Opened(
                    name.getStartPosition(),
                    name.getLength(),
                    "Opened for tests by @GlassBox" + reason));
          }
        });
    result.sort(Comparator.comparingInt(Opened::start));
    return result;
  }

  /** The name of the declaration an annotation is on. */
  private static @Nullable ASTNode name(ASTNode declaration) {
    if (declaration instanceof AbstractTypeDeclaration type) {
      return type.getName();
    }
    if (declaration instanceof MethodDeclaration method) {
      return method.getName();
    }
    if (declaration instanceof FieldDeclaration field && !field.fragments().isEmpty()) {
      return ((VariableDeclarationFragment) field.fragments().get(0)).getName();
    }
    if (declaration instanceof EnumConstantDeclaration constant) {
      return constant.getName();
    }
    if (declaration instanceof SingleVariableDeclaration component
        && component.getParent() instanceof RecordDeclaration) {
      return component.getName();
    }
    return null;
  }

  /** A problem at the annotation's position. */
  static Problem problem(Annotation annotation, Severity severity, String message) {
    return new Problem(annotation.getStartPosition(), annotation.getLength(), severity, message);
  }
}
