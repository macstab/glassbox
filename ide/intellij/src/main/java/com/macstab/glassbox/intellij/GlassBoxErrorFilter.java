/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.jetbrains.annotations.Nullable;

import com.intellij.java.codeserver.highlighting.JavaErrorFilter;
import com.intellij.java.codeserver.highlighting.errors.JavaCompilationError;
import com.intellij.java.codeserver.highlighting.errors.JavaErrorKinds;
import com.intellij.java.codeserver.highlighting.errors.JavaIncompatibleTypeErrorContext;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.JavaResolveResult;
import com.intellij.psi.LambdaUtil;
import com.intellij.psi.PsiAnonymousClass;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaCodeReferenceElement;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodReferenceExpression;
import com.intellij.psi.PsiMethodReferenceUtil;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiSubstitutor;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypes;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
import com.intellij.psi.util.TypeConversionUtil;
import com.macstab.glassbox.rules.TestSources;

/**
 * Suppresses the access errors that GlassBox makes go away in the build: test code using an element
 * opened by {@code @GlassBox} or {@code @GlassBoxFor}, where the GlassBox rules allow it. Main code
 * and every access the rules do not allow keep their errors.
 */
public final class GlassBoxErrorFilter implements JavaErrorFilter {

  /** Creates the filter; the platform instantiates it. */
  public GlassBoxErrorFilter() {}

  @Override
  @SuppressWarnings("unchecked")
  public boolean shouldSuppressError(PsiFile file, JavaCompilationError<?, ?> error) {
    if (file == null || !isTestCode(file)) {
      return false;
    }
    Optional<JavaCompilationError<PsiElement, JavaResolveResult>> access =
        error.forKind(
            JavaErrorKinds.ACCESS_PRIVATE,
            JavaErrorKinds.ACCESS_PROTECTED,
            JavaErrorKinds.ACCESS_PACKAGE_LOCAL);
    if (access.isPresent()) {
      PsiElement target = access.get().context().getElement();
      return target instanceof PsiMember member && OpenedMembers.allows(access.get().psi(), member);
    }
    Optional<JavaCompilationError<PsiElement, JavaResolveResult>> selected =
        error.forKind(JavaErrorKinds.ACCESS_GENERIC_PROBLEM);
    if (selected.isPresent()) {
      return opensQualifyingClass(selected.get().psi());
    }
    Optional<JavaCompilationError<PsiElement, PsiClass>> type =
        error.forKind(JavaErrorKinds.CLASS_NOT_ACCESSIBLE, JavaErrorKinds.TYPE_INACCESSIBLE);
    if (type.isPresent()) {
      return OpenedMembers.allows(type.get().psi(), type.get().context());
    }
    Optional<JavaCompilationError<PsiMethodReferenceExpression, PsiClass>> unresolved =
        error.forKind(JavaErrorKinds.METHOD_REFERENCE_UNRESOLVED_CONSTRUCTOR);
    if (unresolved.isPresent()) {
      return opensReferencedConstructor(unresolved.get().psi());
    }
    Optional<JavaCompilationError<PsiElement, JavaIncompatibleTypeErrorContext>> incompatible =
        error.forKind(JavaErrorKinds.TYPE_INCOMPATIBLE);
    return incompatible.isPresent()
            && incompatible.get().psi() instanceof PsiMethodReferenceExpression reference
        ? opensReferencedConstructor(reference)
        : extendsUnsealedType(error);
  }

  /**
   * Whether a constructor reference fails only because IntelliJ drops the constructors it finds
   * inaccessible first (it reports the reference as unresolved, and the target as incompatible): an
   * opened constructor takes the parameters of the functional interface and its class is the
   * interface's result, as the build resolves it. A constructor counts when it has as many
   * parameters, each assignable from the interface's.
   *
   * @param reference the reference, such as {@code Client::new}
   * @return {@code true} if it is a constructor reference the build allows
   */
  private static boolean opensReferencedConstructor(PsiMethodReferenceExpression reference) {
    if (!reference.isConstructor()) {
      return false;
    }
    // A constructor reference that is reported at all has its class and functional interface.
    PsiClass type =
        Objects.requireNonNull(
            PsiMethodReferenceUtil.getQualifierResolveResult(reference).getContainingClass());
    PsiType interfaceType = reference.getFunctionalInterfaceType();
    PsiMethod function =
        Objects.requireNonNull(LambdaUtil.getFunctionalInterfaceMethod(interfaceType));
    PsiSubstitutor substitutor = PsiUtil.resolveGenericsClassInType(interfaceType).getSubstitutor();
    PsiType result = substitutor.substitute(function.getReturnType());
    if (!PsiTypes.voidType().equals(result)
        && !TypeConversionUtil.isAssignable(
            TypeConversionUtil.erasure(result),
            JavaPsiFacade.getElementFactory(reference.getProject()).createType(type))) {
      return false;
    }
    PsiParameter[] given = function.getParameterList().getParameters();
    for (PsiMethod constructor : type.getConstructors()) {
      PsiParameter[] taken = constructor.getParameterList().getParameters();
      if (taken.length == given.length
          && fits(taken, given, substitutor)
          && OpenedMembers.allows(reference, constructor)) {
        return true;
      }
    }
    return false;
  }

  private static boolean fits(
      PsiParameter[] taken, PsiParameter[] given, PsiSubstitutor substitutor) {
    for (int i = 0; i < taken.length; i++) {
      PsiType offered = TypeConversionUtil.erasure(substitutor.substitute(given[i].getType()));
      if (!TypeConversionUtil.isAssignable(
          TypeConversionUtil.erasure(taken[i].getType()), offered)) {
        return false;
      }
    }
    return true;
  }

  /**
   * Whether the build opens the class a member that is accessible by itself is selected from, which
   * IntelliJ found inaccessible.
   *
   * @param place the reference to the member
   * @return {@code true} if the access to that class is allowed
   */
  static boolean opensQualifyingClass(PsiElement place) {
    PsiClass qualifying = qualifyingClass(place);
    return qualifying != null && OpenedMembers.allows(place, qualifying);
  }

  /**
   * The class a member that is accessible by itself is selected from, which IntelliJ found
   * inaccessible, as javac checks it (JLS 6.6.1): the class a qualifier names, else the type of the
   * qualifier, for example {@code Session} in {@code client.session().close()}, {@code
   * client.session()::close} or {@code client.sessions().length}.
   */
  private static @Nullable PsiClass qualifyingClass(PsiElement place) {
    PsiJavaCodeReferenceElement reference =
        PsiTreeUtil.getNonStrictParentOfType(place, PsiJavaCodeReferenceElement.class);
    PsiElement qualifier = reference == null ? null : reference.getQualifier();
    if (qualifier instanceof PsiJavaCodeReferenceElement named
        && named.resolve() instanceof PsiClass type) {
      return type;
    }
    return qualifier instanceof PsiExpression expression
        ? PsiUtil.resolveClassInType(expression.getType())
        : null;
  }

  /** Extending a sealed type the build unseals for tests ({@code @GlassBox(unseal = true)}). */
  private static boolean extendsUnsealedType(JavaCompilationError<?, ?> error) {
    Optional<
            JavaCompilationError<
                PsiJavaCodeReferenceElement, JavaErrorKinds.SuperclassSubclassContext>>
        notPermitted =
            error.forKind(
                JavaErrorKinds.CLASS_EXTENDS_SEALED_NOT_PERMITTED,
                JavaErrorKinds.CLASS_EXTENDS_SEALED_ANOTHER_PACKAGE,
                JavaErrorKinds.CLASS_EXTENDS_SEALED_ANOTHER_MODULE);
    if (notPermitted.isPresent()) {
      return OpenedMembers.unsealed(notPermitted.get().context().superClass());
    }
    Optional<JavaCompilationError<PsiJavaCodeReferenceElement, PsiClass>> local =
        error.forKind(JavaErrorKinds.CLASS_EXTENDS_SEALED_LOCAL);
    if (local.isPresent()) {
      return OpenedMembers.unsealed(local.get().context())
          || (local.get().psi().resolve() instanceof PsiClass sealed
              && OpenedMembers.unsealed(sealed));
    }
    Optional<JavaCompilationError<PsiAnonymousClass, Void>> anonymous =
        error.forKind(JavaErrorKinds.CLASS_ANONYMOUS_EXTENDS_SEALED);
    if (anonymous.isPresent()) {
      return OpenedMembers.unsealed(anonymous.get().psi().getBaseClassType().resolve());
    }
    Optional<JavaCompilationError<PsiClass, Void>> modifiers =
        error.forKind(
            JavaErrorKinds.CLASS_SEALED_INHERITOR_EXPECTED_MODIFIERS,
            JavaErrorKinds.CLASS_SEALED_INHERITOR_EXPECTED_MODIFIERS_CAN_BE_FINAL);
    if (modifiers.isPresent()) {
      for (PsiClass supertype : modifiers.get().psi().getSupers()) {
        if (supertype.hasModifierProperty(PsiModifier.SEALED)
            && OpenedMembers.unsealed(supertype)) {
          return true;
        }
      }
    }
    return false;
  }

  static boolean isTestCode(PsiFile file) {
    VirtualFile virtualFile = file.getOriginalFile().getVirtualFile();
    if (virtualFile == null) {
      return false;
    }
    boolean indexTest =
        ProjectFileIndex.getInstance(file.getProject()).isInTestSourceContent(virtualFile);
    List<String> roots = OpenedMembers.policy(file).testSourceRoots();
    return isTestCode(roots, virtualFile.getPath(), indexTest);
  }

  /**
   * Decides from the policy's test source roots if given, the project's own test roots otherwise.
   *
   * @param testSourceRoots the policy's test source directories, empty if it names none
   * @param location the file's absolute path
   * @param indexTest the project's own notion of test code, used without a policy
   * @return {@code true} for test code
   */
  static boolean isTestCode(List<String> testSourceRoots, String location, boolean indexTest) {
    return testSourceRoots.isEmpty() ? indexTest : TestSources.isTest(location, testSourceRoots);
  }
}
