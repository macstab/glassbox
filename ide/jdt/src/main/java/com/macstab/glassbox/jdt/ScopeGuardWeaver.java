/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Guards {@code SourceTypeBinding.setSuperClass} and {@code setSuperInterfaces} of the Eclipse
 * compiler against a defect of ECJ (3.46 and the current master): both read {@code
 * sourceSuperType.scope.referenceContext} of a sealed supertype without checking the scope, which
 * is already released when the supertype was compiled earlier in the same run. A local or anonymous
 * class extending such a type then ends the compilation with an internal error instead of a
 * problem.
 *
 * <p>The wrapper calls the original method; if it throws a {@code NullPointerException} and {@link
 * JdtAccess#completeSuperTypes} confirms that a sealed supertype without scope caused it, it
 * completes the method itself (the permitted types of the supertypes that still have a scope, then
 * the field) and returns as the original would.
 */
final class ScopeGuardWeaver {

  private static final String BINDING =
      "org/eclipse/jdt/internal/compiler/lookup/SourceTypeBinding";
  private static final String REFERENCE =
      "Lorg/eclipse/jdt/internal/compiler/lookup/ReferenceBinding;";
  private static final String NPE = "java/lang/NullPointerException";
  private static final String SUFFIX = "$glassbox";
  private static final String HOOKS = "glassbox$hooks";
  private static final String HANDLES = "[Ljava/lang/invoke/MethodHandle;";

  private ScopeGuardWeaver() {}

  /** Returns the woven class, or {@code null} if the class is not {@code SourceTypeBinding}. */
  static byte @Nullable [] weave(String className, byte[] bytes) {
    if (!BINDING.equals(className)) {
      return null;
    }
    ClassReader reader = new ClassReader(bytes);
    // The visibility weaver may have added the hooks to this class already.
    boolean[] hasHooks = {false};
    reader.accept(
        new ClassVisitor(Opcodes.ASM9) {
          @Override
          public org.objectweb.asm.FieldVisitor visitField(
              int access,
              String name,
              String descriptor,
              @Nullable String signature,
              @Nullable Object value) {
            hasHooks[0] |= HOOKS.equals(name);
            return null;
          }
        },
        ClassReader.SKIP_CODE);
    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
    reader.accept(new Wrapper(writer, hasHooks[0]), 0);
    return writer.toByteArray();
  }

  private static final class Wrapper extends ClassVisitor {
    private final boolean hasHooks;
    private boolean initializer;

    Wrapper(ClassVisitor next, boolean hasHooks) {
      super(Opcodes.ASM9, next);
      this.hasHooks = hasHooks;
    }

    @Override
    public MethodVisitor visitMethod(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions) {
      if (name.equals("<clinit>") && !hasHooks) {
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
      String field = guardedField(name, descriptor);
      if (field == null || (access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT)) != 0) {
        return super.visitMethod(access, name, descriptor, signature, exceptions);
      }
      writeWrapper(access, name, descriptor, signature, exceptions, field);
      int renamed =
          (access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL))
              | Opcodes.ACC_PRIVATE;
      return super.visitMethod(renamed, name + SUFFIX, descriptor, signature, exceptions);
    }

    /** The field the method sets, or {@code null} if it is not guarded. */
    private static @Nullable String guardedField(String name, String descriptor) {
      if (name.equals("setSuperClass") && descriptor.equals("(" + REFERENCE + ")" + REFERENCE)) {
        return "superclass";
      }
      if (name.equals("setSuperInterfaces")
          && descriptor.equals("([" + REFERENCE + ")[" + REFERENCE)) {
        return "superInterfaces";
      }
      return null;
    }

    @Override
    public void visitEnd() {
      if (hasHooks) {
        super.visitEnd();
        return;
      }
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
      method.visitLdcInsn(JdtHook.KEY);
      method.visitMethodInsn(
          Opcodes.INVOKEVIRTUAL,
          "java/util/Properties",
          "get",
          "(Ljava/lang/Object;)Ljava/lang/Object;",
          false);
      method.visitTypeInsn(Opcodes.CHECKCAST, HANDLES);
      method.visitFieldInsn(Opcodes.PUTSTATIC, BINDING, HOOKS, HANDLES);
    }

    /**
     * {@code try { return original(types); } catch (NullPointerException e) { if (!hook(types,
     * this)) throw e; this.field = types; return types; }}.
     */
    private void writeWrapper(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions,
        String field) {
      String type = descriptor.substring(1, descriptor.indexOf(')'));
      String frameType = type.startsWith("[") ? type : type.substring(1, type.length() - 1);
      MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
      method.visitCode();
      Label start = new Label();
      Label end = new Label();
      Label handler = new Label();
      Label rethrow = new Label();
      method.visitTryCatchBlock(start, end, handler, NPE);
      method.visitLabel(start);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, BINDING, name + SUFFIX, descriptor, false);
      method.visitLabel(end);
      method.visitInsn(Opcodes.ARETURN);
      method.visitLabel(handler);
      method.visitFrame(
          Opcodes.F_FULL, 2, new Object[] {BINDING, frameType}, 1, new Object[] {NPE});
      method.visitVarInsn(Opcodes.ASTORE, 2);
      // If the hooks were not published, rethrow the original defect instead of risking another
      // NullPointerException on the missing array.
      method.visitFieldInsn(Opcodes.GETSTATIC, BINDING, HOOKS, HANDLES);
      method.visitJumpInsn(Opcodes.IFNULL, rethrow);
      method.visitFieldInsn(Opcodes.GETSTATIC, BINDING, HOOKS, HANDLES);
      method.visitLdcInsn(JdtHook.HOOKS.indexOf("superTypes"));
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
      method.visitJumpInsn(Opcodes.IFEQ, rethrow);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitFieldInsn(Opcodes.PUTFIELD, BINDING, field, type);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitInsn(Opcodes.ARETURN);
      method.visitLabel(rethrow);
      method.visitFrame(
          Opcodes.F_FULL, 3, new Object[] {BINDING, frameType, NPE}, 0, new Object[0]);
      method.visitVarInsn(Opcodes.ALOAD, 2);
      method.visitInsn(Opcodes.ATHROW);
      method.visitMaxs(0, 0);
      method.visitEnd();
    }
  }
}
