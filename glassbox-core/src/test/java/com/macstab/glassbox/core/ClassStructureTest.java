/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.core.internal.ClassStructure;

class ClassStructureTest {

  private static final String SOURCE =
      """
      package p;
      public sealed class A permits B {
        @Deprecated private int f = 1;
        private int g() { return f + 1; }
        protected static final class In {}
      }
      final class B extends A {}
      """;

  private static final String MARKER = "Lcom/macstab/glassbox/internal/GlassBoxOpened;";

  private static byte[] original;

  @BeforeAll
  static void compile(@TempDir Path dir) throws IOException {
    Path out = Fixtures.compile(dir, 17, Map.of("p/A.java", SOURCE));
    original = Files.readAllBytes(out.resolve("p/A.class"));
  }

  @Test
  void aClassIsTheSameAsItself() {
    assertThat(ClassStructure.sameButForOpening(original, original)).isTrue();
  }

  @Test
  void anOpenedCopyIsTheSameWhateverItsAccessMarkerAndDebugInformation() {
    byte[] opened = open(Change.NONE, 0);
    byte[] withoutDebug = open(Change.NONE, ClassReader.SKIP_DEBUG);

    assertThat(opened).isNotEqualTo(original);
    assertThat(ClassStructure.sameButForOpening(opened, original)).isTrue();
    assertThat(ClassStructure.sameButForOpening(original, opened)).isTrue();
    assertThat(ClassStructure.sameButForOpening(withoutDebug, original)).isTrue();
  }

  @Test
  void anotherMemberAnotherCodeOrAnotherAnnotationIsAnotherClass() {
    for (Change change :
        new Change[] {Change.EXTRA_FIELD, Change.OTHER_CODE, Change.EXTRA_ANNOTATION}) {
      assertThat(ClassStructure.sameButForOpening(open(change, 0), original))
          .as(change.name())
          .isFalse();
    }
  }

  private enum Change {
    NONE,
    EXTRA_FIELD,
    OTHER_CODE,
    EXTRA_ANNOTATION
  }

  /** Opens {@link #original} as {@code ClassRewriter} does, and applies one more change. */
  private static byte[] open(Change change, int readFlags) {
    ClassWriter writer = new ClassWriter(0);
    new ClassReader(original).accept(new Opening(writer, change), readFlags);
    return writer.toByteArray();
  }

  private static final class Opening extends ClassVisitor {
    private final Change change;

    Opening(ClassVisitor next, Change change) {
      super(Opcodes.ASM9, next);
      this.change = change;
    }

    private static int open(int access) {
      int cleared = access & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL);
      return cleared | Opcodes.ACC_PUBLIC;
    }

    @Override
    public void visit(
        int version,
        int access,
        String name,
        String signature,
        String superName,
        String[] interfaces) {
      super.visit(version, open(access), name, signature, superName, interfaces);
    }

    @Override
    public void visitPermittedSubclass(String permittedSubclass) {}

    @Override
    public void visitInnerClass(String name, String outerName, String innerName, int access) {
      super.visitInnerClass(name, outerName, innerName, open(access));
    }

    @Override
    public FieldVisitor visitField(
        int access, String name, String descriptor, String signature, Object value) {
      return super.visitField(open(access), name, descriptor, signature, value);
    }

    @Override
    public MethodVisitor visitMethod(
        int access, String name, String descriptor, String signature, String[] exceptions) {
      MethodVisitor next = super.visitMethod(open(access), name, descriptor, signature, exceptions);
      if (change != Change.OTHER_CODE || !name.equals("g")) {
        return next;
      }
      return new MethodVisitor(Opcodes.ASM9, next) {
        @Override
        public void visitInsn(int opcode) {
          super.visitInsn(opcode == Opcodes.IADD ? Opcodes.ISUB : opcode);
        }
      };
    }

    @Override
    public void visitEnd() {
      super.visitAnnotation(MARKER, false).visitEnd();
      if (change == Change.EXTRA_ANNOTATION) {
        super.visitAnnotation("Lp/Other;", true).visitEnd();
      }
      if (change == Change.EXTRA_FIELD) {
        super.visitField(Opcodes.ACC_PUBLIC, "extra", "I", null, null).visitEnd();
      }
      super.visitEnd();
    }
  }
}
