/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.agent;

import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Writes the start of a woven class's static initializer, which fetches the method handles of a
 * hook class into the synthetic field {@code glassbox$hooks}.
 *
 * <p>The woven class asks the system class loader, which loaded the agent, for the hook class by
 * reflection: the compiler's own loader (an OSGi bundle for Eclipse and the Java language server, a
 * NetBeans module class loader, or javac's own module) need not see the agent, and reflection needs
 * no module readability. Any failure leaves the field {@code null}; the woven methods then keep the
 * compiler's own behaviour. The two frames are written by hand and keep the locals of the
 * initializer empty, so the frames of the original initializer that follows stay valid.
 *
 * <p>Shared by the javac agent's weavers ({@code JavacHook}) and the ECJ agent's weavers ({@code
 * JdtHook}): both weave compiler classes that cannot name their hook class directly, and both fetch
 * the handles this way instead of the system properties, which pin the handles under a key that
 * every tool copying system properties as strings (NetBeans, among others) would corrupt.
 */
public final class HookLoader {

  /** The synthetic field a woven class keeps the handles in. */
  public static final String FIELD = "glassbox$hooks";

  /** The field's descriptor. */
  public static final String HANDLES = "[Ljava/lang/invoke/MethodHandle;";

  private HookLoader() {}

  /**
   * {@code try { <owner>.glassbox$hooks = (MethodHandle[]) Class.forName(hookClass, false,
   * ClassLoader.getSystemClassLoader()).getMethod("handles").invoke(null); } catch (Throwable e)
   * {}}.
   *
   * @param method the method visitor, positioned at the start of a static initializer
   * @param owner the internal name of the class being woven, which declares {@link #FIELD}
   * @param hookClass the binary name of the hook class, whose static {@code handles()} method
   *     returns the method handles, in the hook's declared order
   */
  public static void load(MethodVisitor method, String owner, String hookClass) {
    Label start = new Label();
    Label end = new Label();
    Label handler = new Label();
    Label done = new Label();
    method.visitTryCatchBlock(start, end, handler, "java/lang/Throwable");
    method.visitLabel(start);
    method.visitLdcInsn(hookClass);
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
