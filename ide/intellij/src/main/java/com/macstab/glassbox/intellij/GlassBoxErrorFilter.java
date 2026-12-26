/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.jetbrains.annotations.Nullable;

import com.intellij.java.codeserver.highlighting.JavaErrorFilter;
import com.intellij.java.codeserver.highlighting.errors.JavaCompilationError;
import com.intellij.java.codeserver.highlighting.errors.JavaErrorKind;
import com.intellij.java.codeserver.highlighting.errors.JavaErrorKinds;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaResolveResult;
import com.intellij.psi.PsiAnonymousClass;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiExpression;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaCodeReferenceElement;
import com.intellij.psi.PsiMember;
import com.intellij.psi.PsiMethodReferenceExpression;
import com.intellij.psi.PsiModifier;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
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
    return error.psi() instanceof PsiMethodReferenceExpression reference
            && REFERENCE_FAILURES.contains(error.kind())
        ? OpenedReferences.opened(reference) != null
        : extendsUnsealedType(error);
  }

  /**
   * What IntelliJ reports for a method or constructor reference whose accessible overloads do not
   * fit: unresolved, the failed inference, an instance method taken for a static one, and the
   * target that cannot take it.
   */
  private static final Set<JavaErrorKind<?, ?>> REFERENCE_FAILURES =
      Set.of(
          JavaErrorKinds.METHOD_REFERENCE_UNRESOLVED_CONSTRUCTOR,
          JavaErrorKinds.METHOD_REFERENCE_UNRESOLVED_METHOD,
          JavaErrorKinds.METHOD_REFERENCE_INFERENCE_ERROR,
          JavaErrorKinds.METHOD_REFERENCE_NON_STATIC_METHOD_IN_STATIC_CONTEXT,
          JavaErrorKinds.TYPE_INCOMPATIBLE);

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
