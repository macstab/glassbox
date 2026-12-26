/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

/** Only the invisible marker of the GlassBox package is the marker, never a user annotation. */
class OpenedMarkerTest {

  @Test
  void theMarkerIsRecognisedInTheOriginalAndInARelocatedPackage() {
    assertThat(OpenedMarker.isMarker(OpenedMarker.DESCRIPTOR, false)).isTrue();
    assertThat(
            OpenedMarker.isMarker("Lshaded/com/macstab/glassbox/internal/GlassBoxOpened;", false))
        .isTrue();
  }

  @Test
  void aUserAnnotationOfTheSameSimpleNameIsNotTheMarker() {
    assertThat(OpenedMarker.isMarker("Lcom/acme/GlassBoxOpened;", false)).isFalse();
    assertThat(OpenedMarker.isMarker("Lcom/acme/GlassBoxOpened;", true)).isFalse();
    assertThat(OpenedMarker.isMarker("LGlassBoxOpened;", false)).isFalse();
  }

  @Test
  void aVisibleAnnotationIsNotTheMarkerEvenWithTheRightDescriptor() {
    assertThat(OpenedMarker.isMarker(OpenedMarker.DESCRIPTOR, true)).isFalse();
  }

  @Test
  void aClassWithAUserAnnotationOfThatNameIsNotMarkedAndStillGetsTheRealMarker() {
    for (boolean visible : new boolean[] {true, false}) {
      byte[] original = classWith("Lcom/acme/GlassBoxOpened;", visible);

      assertThat(AccessSummary.of(original).isMarkedOpened()).isFalse();

      byte[] rewritten = ClassRewriter.rewrite(original, new Plan());
      assertThat(AccessSummary.of(rewritten).isMarkedOpened()).isTrue();
      assertThat(annotations(rewritten))
          .contains(OpenedMarker.DESCRIPTOR, "Lcom/acme/GlassBoxOpened;");
    }
  }

  @Test
  void rewritingAnOpenedClassAgainKeepsASingleMarker() {
    byte[] once = ClassRewriter.rewrite(classWith("Lcom/acme/Other;", true), new Plan());

    byte[] twice = ClassRewriter.rewrite(once, new Plan());

    assertThat(annotations(twice)).containsOnlyOnce(OpenedMarker.DESCRIPTOR);
    assertThat(AccessSummary.of(twice).isMarkedOpened()).isTrue();
  }

  private static byte[] classWith(String annotation, boolean visible) {
    ClassWriter writer = new ClassWriter(0);
    writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "p/C", null, "java/lang/Object", null);
    writer.visitAnnotation(annotation, visible).visitEnd();
    writer.visitEnd();
    return writer.toByteArray();
  }

  private static List<String> annotations(byte[] bytes) {
    List<String> found = new ArrayList<>();
    new ClassReader(bytes)
        .accept(
            new ClassVisitor(Opcodes.ASM9) {
              @Override
              public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                found.add(descriptor);
                return null;
              }
            },
            0);
    return found;
  }
}
