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
 * Wraps {@code Log.report(JCDiagnostic)} of javac: the hook can drop a diagnostic before javac
 * reports it. GlassBox drops the errors that forbid tests to extend a sealed type opened with
 * {@code unseal = true} ({@link JavacAccess#dropsDiagnostic}); javac's own checks stay, so main
 * code and the exhaustiveness of switches are unchanged.
 *
 * <p>The new method calls the hook through a method handle, like {@link ResolveWeaver}, and needs
 * one stack map frame, which it writes itself.
 */
final class LogWeaver {

  private static final String LOG = "com/sun/tools/javac/util/Log";
  private static final String REPORT = "report";
  private static final String DESCRIPTOR = "(Lcom/sun/tools/javac/util/JCDiagnostic;)V";
  private static final String SUFFIX = "$glassbox";
  private static final String HOOKS = "glassbox$hooks";
  private static final String HANDLES = "[Ljava/lang/invoke/MethodHandle;";

  private LogWeaver() {}

  /** Returns the woven class, or {@code null} if the class is not {@code Log}. */
  static byte @Nullable [] weave(String className, byte[] bytes) {
    if (!LOG.equals(className)) {
      return null;
    }
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
    reader.accept(new Wrapper(writer), 0);
    return writer.toByteArray();
  }

  private static final class Wrapper extends ClassVisitor {
    private boolean initializer;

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
      if (name.equals("<clinit>")) {
        initializer = true;
        return new MethodVisitor(
            Opcodes.ASM9, super.visitMethod(access, name, descriptor, signature, exceptions)) {
          @Override
          public void visitCode() {
            super.visitCode();
            loadHooks(this);
          }
        };
      }
      if (!REPORT.equals(name)
          || !DESCRIPTOR.equals(descriptor)
          || (access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT)) != 0) {
        return super.visitMethod(access, name, descriptor, signature, exceptions);
      }
      writeWrapper(access, signature, exceptions);
      int renamed =
          (access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL))
              | Opcodes.ACC_PRIVATE;
      return super.visitMethod(renamed, name + SUFFIX, descriptor, signature, exceptions);
    }

    @Override
    public void visitEnd() {
      super.visitField(
              Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL | Opcodes.ACC_SYNTHETIC,
              HOOKS,
              HANDLES,
              null,
              null)
          .visitEnd();
      if (!initializer) {
        MethodVisitor method = super.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        method.visitCode();
        loadHooks(method);
        method.visitInsn(Opcodes.RETURN);
        method.visitMaxs(0, 0);
        method.visitEnd();
      }
      super.visitEnd();
    }

    private void loadHooks(MethodVisitor method) {
      method.visitMethodInsn(
          Opcodes.INVOKESTATIC,
          "java/lang/System",
          "getProperties",
          "()Ljava/util/Properties;",
          false);
      method.visitLdcInsn(JavacHook.KEY);
      method.visitMethodInsn(
          Opcodes.INVOKEVIRTUAL,
          "java/util/Properties",
          "get",
          "(Ljava/lang/Object;)Ljava/lang/Object;",
          false);
      method.visitTypeInsn(Opcodes.CHECKCAST, HANDLES);
      method.visitFieldInsn(Opcodes.PUTSTATIC, LOG, HOOKS, HANDLES);
    }

    /**
     * {@code if (glassbox$hooks != null && glassbox$hooks[report].invokeExact(false, diagnostic,
     * this)) return; report$glassbox(diagnostic);}
     */
    private void writeWrapper(
        int access, @Nullable String signature, String @Nullable [] exceptions) {
      MethodVisitor method = super.visitMethod(access, REPORT, DESCRIPTOR, signature, exceptions);
      method.visitCode();
      Label report = new Label();
      // If the hooks were not published, keep the original behaviour (report the diagnostic).
      method.visitFieldInsn(Opcodes.GETSTATIC, LOG, HOOKS, HANDLES);
      method.visitJumpInsn(Opcodes.IFNULL, report);
      method.visitFieldInsn(Opcodes.GETSTATIC, LOG, HOOKS, HANDLES);
      method.visitLdcInsn(JavacHook.HOOKS.indexOf("report"));
      method.visitInsn(Opcodes.AALOAD);
      method.visitInsn(Opcodes.ICONST_0);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitMethodInsn(
          Opcodes.INVOKEVIRTUAL,
          "java/lang/invoke/MethodHandle",
          "invokeExact",
          "(ZLjava/lang/Object;Ljava/lang/Object;)Z",
          false);
      method.visitJumpInsn(Opcodes.IFEQ, report);
      method.visitInsn(Opcodes.RETURN);
      method.visitLabel(report);
      method.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, LOG, REPORT + SUFFIX, DESCRIPTOR, false);
      method.visitInsn(Opcodes.RETURN);
      method.visitMaxs(0, 0);
      method.visitEnd();
    }
  }
}
