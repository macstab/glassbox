/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

import org.eclipse.core.resources.IResource;
import org.eclipse.core.runtime.IPath;
import org.eclipse.core.runtime.IProgressMonitor;
import org.eclipse.jdt.core.IClasspathEntry;
import org.eclipse.jdt.core.ICompilationUnit;
import org.eclipse.jdt.core.IJavaElement;
import org.eclipse.jdt.core.IJavaProject;
import org.eclipse.jdt.core.IPackageFragmentRoot;
import org.eclipse.jdt.core.IType;
import org.eclipse.jdt.core.JavaModelException;
import org.eclipse.jdt.core.dom.AST;
import org.eclipse.jdt.core.dom.ASTParser;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.IBinding;
import org.eclipse.jdt.core.dom.ITypeBinding;
import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.TestSources;

/**
 * A project of the Java model, in Eclipse and in the Java language server of VS Code: test sources
 * are the ones the build's policy names ({@link com.macstab.glassbox.rules.Policy#testSourceRoots()
 * Policy.testSourceRoots()}), or, without a policy yet, the source folders marked as test ({@code
 * test="true"} in {@code .classpath}, set by Buildship and m2e); types of jars and of other
 * projects are libraries.
 */
public final class JavaModelProject implements GlassBoxFixes.Project {

  private final IJavaProject project;

  /**
   * Wraps a Java project.
   *
   * @param project the project
   */
  public JavaModelProject(IJavaProject project) {
    this.project = project;
  }

  /**
   * Tells whether a unit is test code.
   *
   * @param unit the unit
   * @return {@code true} in a test source folder
   */
  public static boolean isTest(@Nullable ICompilationUnit unit) {
    if (unit == null) {
      return false;
    }
    List<String> roots = GlassBoxParticipant.policy(unit).testSourceRoots();
    IResource resource = unit.getResource();
    IPath location = resource == null ? null : resource.getLocation();
    return isTest(
        roots, location == null ? null : location.toOSString(), () -> isTestByClasspath(unit));
  }

  /**
   * Decides from the build's test source roots if the policy names them, the unit's classpath entry
   * otherwise.
   *
   * @param testSourceRoots the policy's test source directories, empty if it names none
   * @param location the unit's absolute file location, {@code null} if unknown
   * @param classpathTest the IDE's own notion of test code, used without a policy or a location
   * @return {@code true} for test code
   */
  static boolean isTest(
      List<String> testSourceRoots, @Nullable String location, BooleanSupplier classpathTest) {
    return testSourceRoots.isEmpty() || location == null
        ? classpathTest.getAsBoolean()
        : TestSources.isTest(location, testSourceRoots);
  }

  /** The classpath entry's {@code test} attribute, the IDE's own notion of test code. */
  private static boolean isTestByClasspath(ICompilationUnit unit) {
    try {
      IPackageFragmentRoot root =
          (IPackageFragmentRoot) unit.getAncestor(IJavaElement.PACKAGE_FRAGMENT_ROOT);
      IClasspathEntry entry = root == null ? null : root.getResolvedClasspathEntry();
      return entry != null && entry.isTest();
    } catch (JavaModelException e) {
      return false;
    }
  }

  @Override
  public Openers.Origin originOf(ITypeBinding type) {
    IJavaElement element = type.getJavaElement();
    if (!(element instanceof IType javaType)
        || javaType.isBinary()
        || !project.equals(javaType.getJavaProject())) {
      return Openers.Origin.LIBRARY;
    }
    return isTest(javaType.getCompilationUnit())
        ? Openers.Origin.TEST_SOURCE
        : Openers.Origin.MAIN_SOURCE;
  }

  @Override
  public @Nullable Session sessionFor(ITypeBinding type) {
    if (!(type.getJavaElement() instanceof IType javaType)
        || javaType.getCompilationUnit() == null) {
      return null;
    }
    ICompilationUnit unit = javaType.getCompilationUnit();
    try {
      return new Session(parse(unit), unit.getSource());
    } catch (JavaModelException e) {
      return null;
    }
  }

  @Override
  public Policy policy() {
    IPath location = project.getProject().getLocation();
    // The policy near the project directory: PolicyFiles.near looks from a file's directory up.
    return location == null
        ? Policy.defaults()
        : PolicyFiles.near(location.toPath().resolve(".project"));
  }

  @Override
  public List<ITypeBinding> subclassesOf(ITypeBinding type) {
    if (!(type.getErasure().getJavaElement() instanceof IType javaType)) {
      return List.of();
    }
    try {
      List<IType> sources = new ArrayList<>();
      for (IType subtype : javaType.newTypeHierarchy(project, null).getAllSubtypes(javaType)) {
        if (!subtype.isBinary() && project.equals(subtype.getJavaProject())) {
          sources.add(subtype);
        }
      }
      if (sources.isEmpty()) {
        return List.of();
      }
      ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
      parser.setProject(project);
      parser.setResolveBindings(true);
      List<ITypeBinding> result = new ArrayList<>();
      for (IBinding binding : parser.createBindings(sources.toArray(IJavaElement[]::new), null)) {
        if (binding instanceof ITypeBinding subclass) {
          result.add(subclass);
        }
      }
      return result;
    } catch (JavaModelException e) {
      return List.of();
    }
  }

  @Override
  public @Nullable ITypeBinding find(String binaryName) {
    try {
      IType type = project.findType(binaryName.replace('$', '.'));
      if (type == null) {
        return null;
      }
      ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
      parser.setProject(project);
      parser.setResolveBindings(true);
      IBinding[] bindings = parser.createBindings(new IJavaElement[] {type}, null);
      return bindings.length == 1 && bindings[0] instanceof ITypeBinding binding ? binding : null;
    } catch (JavaModelException e) {
      return null;
    }
  }

  /**
   * Parses a unit with bindings.
   *
   * @param unit the unit
   * @return its AST
   */
  public static CompilationUnit parse(ICompilationUnit unit) {
    return parse(unit, null);
  }

  /**
   * As {@link #parse(ICompilationUnit)}, cancellable through a monitor the caller already has (a
   * language server command, say), instead of always passing {@code null} to {@code createAST}.
   *
   * @param unit the unit
   * @param monitor the progress monitor, or {@code null}
   * @return its AST
   */
  public static CompilationUnit parse(ICompilationUnit unit, @Nullable IProgressMonitor monitor) {
    ASTParser parser = ASTParser.newParser(AST.getJLSLatest());
    parser.setSource(unit);
    parser.setResolveBindings(true);
    parser.setBindingsRecovery(true);
    return (CompilationUnit) parser.createAST(monitor);
  }
}
