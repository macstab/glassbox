/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;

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

  @Test
  void aStillSealedClassDoesNotWidenEvenWhenRelocated() {
    byte[] sealed = sealed("p/S", true);

    assertThat(AccessSummary.of(sealed).widens(AccessSummary.of(sealed))).isFalse();
    assertThat(AccessSummary.of(sealed("q/S", true)).widensRelocated(AccessSummary.of(sealed)))
        .isFalse();
  }

  @Test
  void aRelocatedCopyComparesOnlyMembersPresentInBothAndNeverAnOverloadItLost() {
    byte[] original = clazz("p/C", Opcodes.ACC_PRIVATE, Opcodes.ACC_PRIVATE);
    // Kept only one of the two overloads that collapse into m(LFoo;)V, and made it public: which
    // of the two it was cannot be told, so it is not compared.
    ClassWriter lostOne = new ClassWriter(0);
    lostOne.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "q/C", null, "java/lang/Object", null);
    lostOne.visitMethod(Opcodes.ACC_PUBLIC, "m", "(Lc/Foo;)V", null, null).visitEnd();
    // A member the original does not have is not a widened one.
    lostOne.visitMethod(Opcodes.ACC_PUBLIC, "added", "(Lc/Foo;)V", null, null).visitEnd();
    lostOne.visitEnd();

    assertThat(AccessSummary.of(lostOne.toByteArray()).widensRelocated(AccessSummary.of(original)))
        .isFalse();
  }

  @Test
  void theIdentityOfAClassWithoutSuperclassOrPackageNamesNoneOfThem() {
    ClassWriter root = new ClassWriter(0);
    root.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "java/lang/Object", null, null, null);
    root.visitEnd();
    ClassWriter topLevel = new ClassWriter(0);
    topLevel.visit(
        Opcodes.V17, Opcodes.ACC_PUBLIC, "Top", null, "Base", new String[] {"java/lang/Runnable"});
    topLevel.visitEnd();

    assertThat(AccessSummary.of(root.toByteArray()).relocationIdentity())
        .isEqualTo("Object:#class");
    assertThat(AccessSummary.of(topLevel.toByteArray()).relocationIdentity())
        .isEqualTo("Top:Base,Runnable#class");
  }

  @Test
  void anInnerClassEntryIsPartOfTheIdentityWithoutItsPackage() throws IOException {
    assertThat(AccessSummary.of(classFile(AccessSummaryTest.class)).relocationIdentity())
        .contains("inner AccessSummaryTest$Shapes")
        .doesNotContain("com/macstab");
  }

  @Test
  void theCodeShapeKeepsEveryInstructionKindAndDropsPackagesAndConstants() throws IOException {
    String shape = AccessSummary.codeShape(classFile(Shapes.class));

    assertThat(shape)
        .matches(instruction(Opcodes.BIPUSH + ""))
        .matches(instruction(Opcodes.IINC + " 1"))
        .matches(instruction(Opcodes.IF_ICMPLE + ""))
        .matches(instruction(Opcodes.INSTANCEOF + " [LString;"))
        .matches(instruction(Opcodes.CHECKCAST + " [LString;"))
        .matches(instruction(Opcodes.NEW + " StringBuilder"))
        .matches(instruction(Opcodes.LDC + ""))
        .matches(instruction(Opcodes.INVOKEDYNAMIC + " makeConcatWithConstants (LString;)LString;"))
        .matches(instruction(Opcodes.TABLESWITCH + ""))
        .matches(instruction(Opcodes.LOOKUPSWITCH + ""))
        .matches(instruction(Opcodes.MULTIANEWARRAY + " [[I"))
        .doesNotContain("java/lang")
        .doesNotContain("bootstrap-constant");
  }

  /** A pattern for a code shape that holds the instruction, delimited as the shape writes it. */
  private static String instruction(String instruction) {
    return "(?s).*[{;]" + java.util.regex.Pattern.quote(instruction) + ";.*";
  }

  private static byte[] classFile(Class<?> type) throws IOException {
    String resource = type.getName().replace('.', '/') + ".class";
    try (InputStream in = type.getClassLoader().getResourceAsStream(resource)) {
      return in.readAllBytes();
    }
  }

  /** One method per kind of instruction the code shape records. */
  @SuppressWarnings("unused")
  private static final class Shapes {

    static int ints(int limit) {
      int value = 100;
      value++;
      return limit > value ? limit : value;
    }

    static String[] arrays(Object value) {
      return value instanceof String[] ? (String[]) value : null;
    }

    static String text(Object value) {
      return new StringBuilder("bootstrap-constant").append(value) + "!";
    }

    static int switches(int key) {
      int dense =
          switch (key) {
            case 0 -> 10;
            case 1 -> 11;
            case 2 -> 12;
            default -> 13;
          };
      int sparse =
          switch (key) {
            case 1 -> 1;
            case 1000 -> 2;
            default -> 3;
          };
      return dense + sparse;
    }

    static int[][] matrix(int size) {
      return new int[size][size];
    }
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
