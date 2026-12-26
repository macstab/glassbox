/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Bindings that lack what the access check reads: the check answers "no access" or leaves the
 * compiler alone instead of failing. The fakes have the shape of the ECJ classes the agent reads
 * reflectively.
 */
class JdtAccessShapeTest {

  @Test
  void anAccessFromAUnitWithoutAFileNameIsNotAllowed() {
    assertThat(JdtAccess.allows(new Object(), new Object())).isFalse();
  }

  @Test
  void aSealedProblemOfAUnitWithoutAFileNameIsKept() {
    assertThat(JdtAccess.dropsSealedProblem(new Object(), new Object())).isFalse();
  }

  // ---- erased names

  /** A type as ECJ reads it: its erasure's readable name still carries the type variables. */
  private record GenericType(String readable) {
    @SuppressWarnings("unused")
    GenericType erasure() {
      return this;
    }

    @SuppressWarnings("unused")
    char[] readableName() {
      return readable.toCharArray();
    }
  }

  @Test
  void theErasedNameDropsTheTypeVariablesOfEveryGenericPart() {
    assertThat(JdtBindings.erasedName(new GenericType("com.acme.Box<K, java.util.List<V>>.Key[]")))
        .isEqualTo("com.acme.Box.Key[]");
  }

  @Test
  void aTypeWithoutAReadableNameHasNoErasedName() {
    assertThat(JdtBindings.erasedName(new Object())).isNull();
  }

  // ---- the ECJ defect workaround of completeSuperTypes

  /** The {@code referenceContext} of a class scope: a type declaration without a permits clause. */
  private record Declaration(Object[] permittedTypes) {}

  private record ClassScope(Declaration referenceContext) {}

  /** A source type: the workaround recognises it by the simple name of its class. */
  private static final class SourceTypeBinding {
    private final ClassScope scope;
    private final List<Object> implicitlyPermitted = new ArrayList<>();

    SourceTypeBinding(ClassScope scope) {
      this.scope = scope;
    }

    @SuppressWarnings("unused")
    boolean isSealed() {
      return true;
    }

    @SuppressWarnings("unused")
    void setImplicitPermittedType(Object binding) {
      implicitlyPermitted.add(binding);
    }
  }

  /** A sealed binary type without a scope: not a source type, so not the defect. */
  private static final class BinaryTypeBinding {
    @SuppressWarnings("unused")
    private final Object scope = null;

    @SuppressWarnings("unused")
    boolean isSealed() {
      return true;
    }
  }

  /** A supertype reference: {@code actualType()} is the binding it stands for. */
  private record SuperType(Object actualType) {}

  @Test
  void aSealedBinarySupertypeWithoutAScopeIsNoDefectAndLeavesTheCompilerAlone() {
    SourceTypeBinding withScope = new SourceTypeBinding(new ClassScope(new Declaration(null)));
    Object binding = new Object();

    boolean completed =
        JdtAccess.completeSuperTypes(
            new Object[] {new SuperType(new BinaryTypeBinding()), new SuperType(withScope)},
            binding);

    assertThat(completed).isFalse();
    assertThat(withScope.implicitlyPermitted).isEmpty();
  }

  @Test
  void aSealedSourceSupertypeWithoutAScopeIsTheDefectAndPermitsTheTypeOnTheOthers() {
    SourceTypeBinding lostScope = new SourceTypeBinding(null);
    SourceTypeBinding withScope = new SourceTypeBinding(new ClassScope(new Declaration(null)));
    Object binding = new Object();

    boolean completed =
        JdtAccess.completeSuperTypes(
            new Object[] {new SuperType(lostScope), new SuperType(withScope)}, binding);

    assertThat(completed).isTrue();
    assertThat(withScope.implicitlyPermitted).containsExactly(binding);
    assertThat(lostScope.implicitlyPermitted).isEmpty();
  }

  // ---- the declaration of a method reached through a parameterized type

  private record ParameterizedMethod(Object original) {}

  @Test
  void aMethodIsMatchedByItsOriginalAndWithoutOneAsItIs() {
    Object declared = new Object();
    Object withoutOriginal = new Object();

    assertThat(JdtAccess.genericDeclaration(new ParameterizedMethod(declared))).isSameAs(declared);
    assertThat(JdtAccess.genericDeclaration(withoutOriginal)).isSameAs(withoutOriginal);
  }
}
