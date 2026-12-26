/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.jetbrains.annotations.Nullable;

import com.intellij.codeInsight.ExceptionUtil;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.LambdaUtil;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassType;
import com.intellij.psi.PsiEllipsisType;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiMethodReferenceExpression;
import com.intellij.psi.PsiMethodReferenceUtil;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiSubstitutor;
import com.intellij.psi.PsiType;
import com.intellij.psi.PsiTypes;
import com.intellij.psi.util.PsiUtil;
import com.intellij.psi.util.TypeConversionUtil;

/**
 * The method or constructor an opened member makes a method reference resolve to. IntelliJ drops
 * the inaccessible overloads before it resolves a reference such as {@code Client::new} or {@code
 * Factory::make} and reports it unresolved when no accessible one fits, while the build resolves it
 * to the opened one, so the editor needs the same choice to stay silent, and to keep the checked
 * exceptions that choice throws.
 */
final class OpenedReferences {

  private OpenedReferences() {}

  /**
   * The opened constructor or method of the reference's class that the functional interface fits,
   * as javac applies it (JLS 15.13.1): by the parameters in the strict, the loose and the variable
   * arity phase, the first parameter being the receiver of a {@code Type::instanceMethod}, and by
   * the result. It must be allowed for the test class the reference is in.
   *
   * @param reference a method or constructor reference that IntelliJ reports
   * @return the opened member, {@code null} if there is none
   */
  static @Nullable PsiMethod opened(PsiMethodReferenceExpression reference) {
    PsiType interfaceType = reference.getFunctionalInterfaceType();
    PsiMethod function = LambdaUtil.getFunctionalInterfaceMethod(interfaceType);
    PsiClass type =
        PsiMethodReferenceUtil.getQualifierResolveResult(reference).getContainingClass();
    // Without a functional interface or a class there is nothing to fit: its own error stays.
    if (function == null || type == null) {
      return null;
    }
    PsiSubstitutor substitutor = PsiUtil.resolveGenericsClassInType(interfaceType).getSubstitutor();
    PsiMethod[] candidates =
        reference.isConstructor()
            ? type.getConstructors()
            : type.findMethodsByName(reference.getReferenceName(), true);
    List<PsiType> given = new ArrayList<>();
    for (PsiParameter parameter : function.getParameterList().getParameters()) {
      given.add(TypeConversionUtil.erasure(substitutor.substitute(parameter.getType())));
    }
    PsiType result = substitutor.substitute(function.getReturnType());
    boolean typeQualified = PsiMethodReferenceUtil.isStaticallyReferenced(reference);
    for (PsiMethod candidate : candidates) {
      if (fits(candidate, type, given, result, typeQualified)
          && OpenedMembers.allows(reference, candidate)) {
        return candidate;
      }
    }
    return null;
  }

  private static boolean fits(
      PsiMethod candidate,
      PsiClass type,
      List<PsiType> given,
      PsiType result,
      boolean typeQualified) {
    List<PsiType> arguments = given;
    if (!candidate.isConstructor()
        && !candidate.hasModifierProperty(com.intellij.psi.PsiModifier.STATIC)) {
      // Type::instanceMethod takes its receiver first; expression::instanceMethod has it already.
      if (typeQualified) {
        if (given.isEmpty()
            || !isAssignable(
                JavaPsiFacade.getElementFactory(type.getProject()).createType(type),
                given.get(0))) {
          return false;
        }
        arguments = given.subList(1, given.size());
      }
    } else if (!candidate.isConstructor() && !typeQualified) {
      return false; // expression::staticMethod is no reference
    }
    return takes(candidate, arguments) && returns(candidate, type, result);
  }

  /** The strict and loose phases (same count) or, for a variable arity method, the third. */
  private static boolean takes(PsiMethod candidate, List<PsiType> arguments) {
    PsiParameter[] parameters = candidate.getParameterList().getParameters();
    if (parameters.length == arguments.size()
        && assignable(parameters, arguments, parameters.length)) {
      return true;
    }
    if (!candidate.isVarArgs() || arguments.size() < parameters.length - 1) {
      return false;
    }
    PsiEllipsisType last = (PsiEllipsisType) parameters[parameters.length - 1].getType();
    PsiType element = TypeConversionUtil.erasure(last.getComponentType());
    return assignable(parameters, arguments, parameters.length - 1)
        && arguments.subList(parameters.length - 1, arguments.size()).stream()
            .allMatch(argument -> isAssignable(element, argument));
  }

  private static boolean assignable(PsiParameter[] parameters, List<PsiType> arguments, int count) {
    for (int i = 0; i < count; i++) {
      if (!isAssignable(parameters[i].getType(), arguments.get(i))) {
        return false;
      }
    }
    return true;
  }

  private static boolean isAssignable(PsiType parameter, PsiType argument) {
    return TypeConversionUtil.isAssignable(TypeConversionUtil.erasure(parameter), argument);
  }

  /** A {@code void} function takes any result; else the result must convert to its. */
  private static boolean returns(PsiMethod candidate, PsiClass type, PsiType result) {
    if (PsiTypes.voidType().equals(result)) {
      return true;
    }
    PsiType produced =
        candidate.isConstructor()
            ? JavaPsiFacade.getElementFactory(type.getProject()).createType(type)
            : candidate.getReturnType();
    return !PsiTypes.voidType().equals(produced)
        && TypeConversionUtil.isAssignable(
            TypeConversionUtil.erasure(result), TypeConversionUtil.erasure(produced));
  }

  /**
   * The checked exceptions of the opened member that the functional interface's method does not
   * declare: as javac reports them for the reference.
   *
   * @param reference the reference
   * @param target the member it resolves to, {@link #opened}
   * @return the exceptions nothing handles, empty if none
   */
  static List<PsiClassType> unhandled(PsiMethodReferenceExpression reference, PsiMethod target) {
    PsiType interfaceType = reference.getFunctionalInterfaceType();
    PsiSubstitutor substitutor = PsiUtil.resolveGenericsClassInType(interfaceType).getSubstitutor();
    PsiClassType[] declared =
        Objects.requireNonNull(LambdaUtil.getFunctionalInterfaceMethod(interfaceType))
            .getThrowsList()
            .getReferencedTypes();
    List<PsiClassType> unhandled = new ArrayList<>();
    for (PsiClassType thrown : target.getThrowsList().getReferencedTypes()) {
      if (!ExceptionUtil.isUncheckedException(thrown)
          && java.util.Arrays.stream(declared)
              .noneMatch(allowed ->
                  TypeConversionUtil.isAssignable(substitutor.substitute(allowed), thrown))) {
        unhandled.add(thrown);
      }
    }
    return unhandled;
  }
}
