/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Guards {@code Lower.needsProtectedAccess} of javac for the accesses GlassBox opens.
 *
 * <p>Once an access passes the attribution without an error, {@code Lower} (the desugaring, which
 * only runs for a compilation without errors) routes a protected member of another package through
 * an accessor in an enclosing subclass of the declaring class. An access that only GlassBox allows
 * has none: the test class is no subclass, and {@code Lower.accessClass} walks past the outermost
 * class and fails with a {@link NullPointerException}. Such an access needs no accessor, because
 * the member is opened in the classes the test runs against; the new method answers {@code false}
 * for it, and keeps javac's answer for every access that has an enclosing subclass.
 *
 * <p>The original method is renamed to {@code needsProtectedAccess$glassbox}; the code of {@code
 * Lower} is not changed. The new method needs two stack map frames, which it writes itself.
 */
final class LowerWeaver {

  private static final String LOWER = "com/sun/tools/javac/comp/Lower";
  private static final String SYMBOL = "com/sun/tools/javac/code/Symbol";
  private static final String TREE = "com/sun/tools/javac/tree/JCTree";
  private static final String NAME = "needsProtectedAccess";
  private static final String DESCRIPTOR = "(L" + SYMBOL + ";L" + TREE + ";)Z";
  private static final String METHOD = NAME + DESCRIPTOR;
  private static final String ACCESS_CLASS = "accessClass";
  private static final String ACCESS_CLASS_DESCRIPTOR =
      "(L" + SYMBOL + ";ZL" + TREE + ";)L" + SYMBOL + "$ClassSymbol;";
  private static final String SUFFIX = "$glassbox";

  private LowerWeaver() {}

  /** Returns the woven class, or {@code null} if the class is not {@code Lower}. */
  static byte @Nullable [] weave(String className, byte[] bytes) {
    if (!LOWER.equals(className)) {
      return null;
    }
    ClassReader reader = new ClassReader(bytes);
    // Only maximum stack sizes are computed; frames of the original code are copied as they are.
    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
    reader.accept(new Wrapper(writer), 0);
    return writer.toByteArray();
  }

  private static final class Wrapper extends ClassVisitor {

    Wrapper(ClassVisitor next) {
      super(Opcodes.ASM9, next);
    }

    @Override
    public MethodVisitor visitMethod(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions) {
      if (!METHOD.equals(name + descriptor)) {
        return super.visitMethod(access, name, descriptor, signature, exceptions);
      }
      writeWrapper(access, signature, exceptions);
      int renamed =
          (access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL))
              | Opcodes.ACC_PRIVATE;
      return super.visitMethod(renamed, name + SUFFIX, descriptor, signature, exceptions);
    }

    /**
     * {@code if (!needsProtectedAccess$glassbox(sym, tree)) return false; try { accessClass(sym,
     * true, tree); return true; } catch (NullPointerException e) { return false; }}
     */
    private void writeWrapper(
        int access, @Nullable String signature, String @Nullable [] exceptions) {
      MethodVisitor method = super.visitMethod(access, NAME, DESCRIPTOR, signature, exceptions);
      method.visitCode();
      Label start = new Label();
      Label end = new Label();
      Label handler = new Label();
      Label direct = new Label();
      method.visitTryCatchBlock(start, end, handler, "java/lang/NullPointerException");
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitVarInsn(Opcodes.ALOAD, 2);
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, LOWER, NAME + SUFFIX, DESCRIPTOR, false);
      method.visitJumpInsn(Opcodes.IFEQ, direct);
      method.visitLabel(start);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitInsn(Opcodes.ICONST_1);
      method.visitVarInsn(Opcodes.ALOAD, 2);
      method.visitMethodInsn(
          Opcodes.INVOKEVIRTUAL, LOWER, ACCESS_CLASS, ACCESS_CLASS_DESCRIPTOR, false);
      method.visitInsn(Opcodes.POP);
      method.visitLabel(end);
      method.visitInsn(Opcodes.ICONST_1);
      method.visitInsn(Opcodes.IRETURN);
      method.visitLabel(handler);
      method.visitFrame(
          Opcodes.F_SAME1, 0, null, 1, new Object[] {"java/lang/NullPointerException"});
      method.visitInsn(Opcodes.POP);
      method.visitLabel(direct);
      method.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
      method.visitInsn(Opcodes.ICONST_0);
      method.visitInsn(Opcodes.IRETURN);
      method.visitMaxs(0, 0);
      method.visitEnd();
    }
  }
}
