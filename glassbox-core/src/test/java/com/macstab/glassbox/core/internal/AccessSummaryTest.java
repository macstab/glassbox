/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/**
 * Same-class comparisons keep package names in the member keys; only the relocation identity and
 * the comparison with a relocated copy ignore them.
 */
class AccessSummaryTest {

  @Test
  void overloadsThatDifferOnlyInThePackageOfAParameterAreComparedSeparately() {
    byte[] original = clazz("p/C", Opcodes.ACC_PRIVATE, Opcodes.ACC_PRIVATE);
    byte[] widenedFirst = clazz("p/C", Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE);

    assertThat(AccessSummary.of(widenedFirst).widens(AccessSummary.of(original))).isTrue();
    assertThat(AccessSummary.of(original).widens(AccessSummary.of(original))).isFalse();
  }

  @Test
  void aRelocatedCopyIsComparedWithoutPackagesAndStillSeesAWidenedOverload() {
    byte[] original = clazz("p/C", Opcodes.ACC_PRIVATE, Opcodes.ACC_PRIVATE);
    byte[] relocated = clazz("q/C", Opcodes.ACC_PRIVATE, Opcodes.ACC_PRIVATE);
    byte[] relocatedWidened = clazz("q/C", Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE);

    assertThat(AccessSummary.of(relocated).relocationIdentity())
        .isEqualTo(AccessSummary.of(original).relocationIdentity());
    assertThat(AccessSummary.of(relocated).widensRelocated(AccessSummary.of(original))).isFalse();
    assertThat(AccessSummary.of(relocatedWidened).widensRelocated(AccessSummary.of(original)))
        .isTrue();
  }

  @Test
  void aMemberThatLostFinalWidensEvenWithTheSameVisibility() {
    byte[] original = clazz("p/C", Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, Opcodes.ACC_PRIVATE);
    byte[] droppedFinal = clazz("p/C", Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE);
    byte[] relocatedDroppedFinal = clazz("q/C", Opcodes.ACC_PUBLIC, Opcodes.ACC_PRIVATE);

    assertThat(AccessSummary.of(droppedFinal).widens(AccessSummary.of(original))).isTrue();
    assertThat(AccessSummary.of(original).widens(AccessSummary.of(droppedFinal))).isFalse();
    assertThat(AccessSummary.of(relocatedDroppedFinal).widensRelocated(AccessSummary.of(original)))
        .isTrue();
  }

  @Test
  void aClassThatLostItsPermittedSubclassesWidens() {
    byte[] sealed = sealed("p/S", true);
    byte[] unsealed = sealed("p/S", false);

    assertThat(AccessSummary.of(unsealed).widens(AccessSummary.of(sealed))).isTrue();
    assertThat(AccessSummary.of(sealed("q/S", false)).widensRelocated(AccessSummary.of(sealed)))
        .isTrue();
    assertThat(AccessSummary.of(sealed).widens(AccessSummary.of(unsealed))).isFalse();
  }

  private static byte[] sealed(String name, boolean permits) {
    ClassWriter writer = new ClassWriter(0);
    writer.visit(
        Opcodes.V17,
        Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
        name,
        null,
        "java/lang/Object",
        null);
    if (permits) {
      writer.visitPermittedSubclass("p/Impl");
    }
    writer.visitEnd();
    return writer.toByteArray();
  }

  /** A class with {@code m(a/Foo)} and {@code m(b/Foo)} of the given access, in that order. */
  private static byte[] clazz(String name, int accessA, int accessB) {
    ClassWriter writer = new ClassWriter(0);
    writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null);
    writer.visitMethod(accessA, "m", "(La/Foo;)V", null, null).visitEnd();
    writer.visitMethod(accessB, "m", "(Lb/Foo;)V", null, null).visitEnd();
    writer.visitEnd();
    return writer.toByteArray();
  }
}
