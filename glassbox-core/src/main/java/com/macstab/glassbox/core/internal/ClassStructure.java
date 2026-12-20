/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.Arrays;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Tells whether two class files are the same class but for what opening changes: {@link
 * ClassRewriter} rewrites the visibility of the class, its {@code InnerClasses} entries, fields and
 * methods, may drop {@code PermittedSubclasses}, and adds the {@link OpenedMarker}.
 *
 * <p>Both class files are rewritten to one canonical form and their bytes are compared: the
 * visibility and {@code final} bits are cleared, {@code PermittedSubclasses} and the marker are
 * dropped, and debug information (source file, line numbers, local variable tables, parameter
 * names) and stack map frames are not read, so a tool that strips them does not hide a copy. All
 * else, every member with its signature and annotations, the supertypes, the nest and every
 * instruction with its constants, must be equal.
 */
public final class ClassStructure {

  private static final int OPENABLE_FLAGS =
      Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_PRIVATE | Opcodes.ACC_FINAL;

  private ClassStructure() {}

  /**
   * Compares two class files, ignoring what opening changes.
   *
   * @param bytes one class file
   * @param other the other class file
   * @return {@code true} if one is the other, or the other opened
   */
  public static boolean sameButForOpening(byte[] bytes, byte[] other) {
    return Arrays.equals(canonical(bytes), canonical(other));
  }

  private static byte[] canonical(byte[] bytes) {
    ClassWriter writer = new ClassWriter(0);
    new ClassReader(bytes)
        .accept(new Canonical(writer), ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    return writer.toByteArray();
  }

  private static final class Canonical extends ClassVisitor {

    Canonical(ClassVisitor next) {
      super(ClassScanner.API, next);
    }

    @Override
    public void visit(
        int version,
        int access,
        String name,
        @Nullable String signature,
        @Nullable String superName,
        String @Nullable [] interfaces) {
      super.visit(version, access & ~OPENABLE_FLAGS, name, signature, superName, interfaces);
    }

    @Override
    public @Nullable AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
      return OpenedMarker.isMarker(descriptor, visible)
          ? null
          : super.visitAnnotation(descriptor, visible);
    }

    @Override
    public void visitPermittedSubclass(String permittedSubclass) {
      // Opening may drop it; it is not compared.
    }

    @Override
    public void visitInnerClass(
        String name, @Nullable String outerName, @Nullable String innerName, int access) {
      super.visitInnerClass(name, outerName, innerName, access & ~OPENABLE_FLAGS);
    }

    @Override
    public FieldVisitor visitField(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        @Nullable Object value) {
      return super.visitField(access & ~OPENABLE_FLAGS, name, descriptor, signature, value);
    }

    @Override
    public MethodVisitor visitMethod(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions) {
      return super.visitMethod(access & ~OPENABLE_FLAGS, name, descriptor, signature, exceptions);
    }
  }
}
