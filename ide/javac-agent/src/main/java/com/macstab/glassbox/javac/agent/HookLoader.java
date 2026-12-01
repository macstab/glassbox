/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Writes the start of a woven class's static initializer, which fetches the method handles of the
 * hooks into the synthetic field {@code glassbox$hooks}.
 *
 * <p>The woven class asks the system class loader, which loaded the agent, for {@link JavacHook} by
 * reflection: javac's own loader, in NetBeans a module class loader, need not see the agent, and
 * reflection needs no module readability. Any failure leaves the field {@code null}; the woven
 * methods then keep javac's behaviour. The two frames are written by hand and keep the locals of
 * the initializer empty, so the frames of the original initializer that follows stay valid.
 */
final class HookLoader {

  static final String FIELD = "glassbox$hooks";
  static final String HANDLES = "[Ljava/lang/invoke/MethodHandle;";

  private HookLoader() {}

  /**
   * {@code try { glassbox$hooks = (MethodHandle[]) Class.forName(JavacHook, false,
   * ClassLoader.getSystemClassLoader()).getMethod("handles").invoke(null); } catch (Throwable e)
   * {}}.
   */
  static void load(MethodVisitor method, String owner) {
    Label start = new Label();
    Label end = new Label();
    Label handler = new Label();
    Label done = new Label();
    method.visitTryCatchBlock(start, end, handler, "java/lang/Throwable");
    method.visitLabel(start);
    method.visitLdcInsn(JavacHook.class.getName());
    method.visitInsn(Opcodes.ICONST_0);
    method.visitMethodInsn(
        Opcodes.INVOKESTATIC,
        "java/lang/ClassLoader",
        "getSystemClassLoader",
        "()Ljava/lang/ClassLoader;",
        false);
    method.visitMethodInsn(
        Opcodes.INVOKESTATIC,
        "java/lang/Class",
        "forName",
        "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;",
        false);
    method.visitLdcInsn("handles");
    method.visitInsn(Opcodes.ICONST_0);
    method.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Class");
    method.visitMethodInsn(
        Opcodes.INVOKEVIRTUAL,
        "java/lang/Class",
        "getMethod",
        "(Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
        false);
    method.visitInsn(Opcodes.ACONST_NULL);
    method.visitInsn(Opcodes.ICONST_0);
    method.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
    method.visitMethodInsn(
        Opcodes.INVOKEVIRTUAL,
        "java/lang/reflect/Method",
        "invoke",
        "(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;",
        false);
    method.visitTypeInsn(Opcodes.CHECKCAST, HANDLES);
    method.visitFieldInsn(Opcodes.PUTSTATIC, owner, FIELD, HANDLES);
    method.visitLabel(end);
    method.visitJumpInsn(Opcodes.GOTO, done);
    method.visitLabel(handler);
    method.visitFrame(Opcodes.F_SAME1, 0, null, 1, new Object[] {"java/lang/Throwable"});
    method.visitInsn(Opcodes.POP);
    method.visitLabel(done);
    method.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
  }
}
