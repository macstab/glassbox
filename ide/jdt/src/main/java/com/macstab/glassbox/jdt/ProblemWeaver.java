/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * Wraps the problems of the Eclipse compiler that forbid extending a sealed type: the hook can drop
 * them. GlassBox drops them in test code for types opened with {@code @GlassBox(unseal = true)}
 * ({@link JdtAccess#dropsSealedProblem}), as the build's test copy is not sealed; the compiler's
 * own analysis stays unchanged.
 *
 * <p>Anonymous classes are left out: after reporting one, ECJ replaces its sealed supertype with
 * {@code Object}, so dropping the problem would leave an inconsistent class; tests use a named
 * nested or local class instead.
 *
 * <p>The new method calls the hook through a method handle, like {@link VisibilityWeaver}, and
 * needs one stack map frame, which it writes itself.
 */
final class ProblemWeaver {

  private static final String REPORTER =
      "org/eclipse/jdt/internal/compiler/problem/ProblemReporter";
  private static final String LOOKUP = "Lorg/eclipse/jdt/internal/compiler/lookup/";
  private static final String AST = "Lorg/eclipse/jdt/internal/compiler/ast/";
  private static final String SUFFIX = "$glassbox";
  private static final String HOOKS = "glassbox$hooks";
  private static final String HANDLES = "[Ljava/lang/invoke/MethodHandle;";

  /** The wrapped problems: name, then descriptor to the argument slot of the sealed type. */
  private static final Map<String, Map<String, Integer>> TARGETS =
      Map.of(
          "sealedSupertypeDoesNotPermit",
          Map.of(
              "("
                  + LOOKUP
                  + "SourceTypeBinding;"
                  + AST
                  + "TypeReference;"
                  + LOOKUP
                  + "TypeBinding;)V",
              3),
          "permittedTypeNeedsModifier",
          Map.of(
              "("
                  + LOOKUP
                  + "SourceTypeBinding;"
                  + AST
                  + "TypeDeclaration;"
                  + LOOKUP
                  + "TypeBinding;)V",
              3),
          "localTypeMayNotBePermittedType",
          Map.of(
              "("
                  + LOOKUP
                  + "SourceTypeBinding;"
                  + AST
                  + "TypeReference;"
                  + LOOKUP
                  + "TypeBinding;)V",
              3));

  private ProblemWeaver() {}

  /** Returns the woven class, or {@code null} if the class is not the problem reporter. */
  static byte @Nullable [] weave(String className, byte[] bytes) {
    if (!REPORTER.equals(className)) {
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
      Integer sealed = TARGETS.getOrDefault(name, Map.of()).get(descriptor);
      if (sealed == null || (access & (Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT)) != 0) {
        return super.visitMethod(access, name, descriptor, signature, exceptions);
      }
      writeWrapper(access, name, descriptor, signature, exceptions, sealed);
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
      method.visitLdcInsn(JdtHook.KEY);
      method.visitMethodInsn(
          Opcodes.INVOKEVIRTUAL,
          "java/util/Properties",
          "get",
          "(Ljava/lang/Object;)Ljava/lang/Object;",
          false);
      method.visitTypeInsn(Opcodes.CHECKCAST, HANDLES);
      method.visitFieldInsn(Opcodes.PUTSTATIC, REPORTER, HOOKS, HANDLES);
    }

    /**
     * {@code if (glassbox$hooks != null && glassbox$hooks[sealed].invokeExact(false, sealedType,
     * this)) return; …}.
     */
    private void writeWrapper(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions,
        int sealed) {
      MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
      method.visitCode();
      Label report = new Label();
      // If the hooks were not published, keep the original behaviour (report the problem).
      method.visitFieldInsn(Opcodes.GETSTATIC, REPORTER, HOOKS, HANDLES);
      method.visitJumpInsn(Opcodes.IFNULL, report);
      method.visitFieldInsn(Opcodes.GETSTATIC, REPORTER, HOOKS, HANDLES);
      method.visitLdcInsn(JdtHook.HOOKS.indexOf("sealed"));
      method.visitInsn(Opcodes.AALOAD);
      method.visitInsn(Opcodes.ICONST_0);
      method.visitVarInsn(Opcodes.ALOAD, sealed);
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
      Type[] arguments = Type.getArgumentTypes(descriptor);
      for (int i = 0; i < arguments.length; i++) {
        method.visitVarInsn(Opcodes.ALOAD, i + 1);
      }
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, REPORTER, name + SUFFIX, descriptor, false);
      method.visitInsn(Opcodes.RETURN);
      method.visitMaxs(0, 0);
      method.visitEnd();
    }
  }
}
