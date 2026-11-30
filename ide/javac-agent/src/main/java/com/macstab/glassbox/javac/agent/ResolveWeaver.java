/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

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
 * Wraps the visibility checks of javac, {@code Resolve.isAccessible} for types and for members.
 *
 * <p>Each wrapped method is renamed to {@code isAccessible$glassbox} and replaced by a method that
 * calls it and passes the result, the symbol and the environment to {@link JavacHook}; the original
 * code is not changed. If the hooks were not published, the new method falls back to the renamed
 * method's own result instead of dereferencing the missing array, which needs one stack map frame,
 * written by hand.
 *
 * <p>The woven class does not name {@code JavacHook}: javac lives in the module {@code
 * jdk.compiler} or, in NetBeans, in a module class loader; neither sees the bootstrap class path.
 * The class gets the method handles of the hook from the system properties instead ({@link
 * JavacHook#KEY}).
 */
final class ResolveWeaver {

  private static final String RESOLVE = "com/sun/tools/javac/comp/Resolve";
  private static final String ENV = "Lcom/sun/tools/javac/comp/Env;";
  private static final String CODE = "com/sun/tools/javac/code/";
  private static final String NAME = "isAccessible";
  private static final String SUFFIX = "$glassbox";
  private static final String HOOKS = "glassbox$hooks";
  private static final String HANDLES = "[Ljava/lang/invoke/MethodHandle;";

  /** The wrapped methods: descriptor to the hook and the argument positions of symbol and env. */
  private record Target(String hook, int symbol, int env) {}

  private static final Map<String, Target> TARGETS =
      Map.of(
          "(" + ENV + "L" + CODE + "Symbol$TypeSymbol;Z)Z",
          new Target("type", 2, 1),
          "(" + ENV + "L" + CODE + "Type;L" + CODE + "Symbol;Z)Z",
          new Target("member", 3, 1));

  private ResolveWeaver() {}

  /** Returns the woven class, or {@code null} if the class is not {@code Resolve}. */
  static byte @Nullable [] weave(String className, byte[] bytes) {
    if (!RESOLVE.equals(className)) {
      return null;
    }
    ClassReader reader = new ClassReader(bytes);
    // Only maximum stack sizes are computed; frames of the original code are copied as they are.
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
        // The hooks are loaded first; the original initializer follows unchanged.
        return new MethodVisitor(
            Opcodes.ASM9, super.visitMethod(access, name, descriptor, signature, exceptions)) {
          @Override
          public void visitCode() {
            super.visitCode();
            loadHooks(this);
          }
        };
      }
      Target target = NAME.equals(name) ? TARGETS.get(descriptor) : null;
      if (target == null || (access & Opcodes.ACC_STATIC) != 0) {
        return super.visitMethod(access, name, descriptor, signature, exceptions);
      }
      writeWrapper(access, name, descriptor, signature, exceptions, target);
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

    /** {@code glassbox$hooks = (MethodHandle[]) System.getProperties().get(JavacHook.KEY)}. */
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
      method.visitFieldInsn(Opcodes.PUTSTATIC, RESOLVE, HOOKS, HANDLES);
    }

    private void writeWrapper(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions,
        Target target) {
      MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
      method.visitCode();
      Type[] arguments = Type.getArgumentTypes(descriptor);
      // If the hooks were not published, fall back to the original result instead of
      // dereferencing a null array.
      Label fallback = new Label();
      method.visitFieldInsn(Opcodes.GETSTATIC, RESOLVE, HOOKS, HANDLES);
      method.visitJumpInsn(Opcodes.IFNULL, fallback);
      // glassbox$hooks[hook].invokeExact(original(...), symbol, env)
      method.visitFieldInsn(Opcodes.GETSTATIC, RESOLVE, HOOKS, HANDLES);
      method.visitLdcInsn(JavacHook.HOOKS.indexOf(target.hook()));
      method.visitInsn(Opcodes.AALOAD);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      loadArguments(method, arguments);
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, RESOLVE, name + SUFFIX, descriptor, false);
      // All arguments before the boolean are references, one slot each.
      method.visitVarInsn(Opcodes.ALOAD, target.symbol());
      method.visitVarInsn(Opcodes.ALOAD, target.env());
      method.visitMethodInsn(
          Opcodes.INVOKEVIRTUAL,
          "java/lang/invoke/MethodHandle",
          "invokeExact",
          "(ZLjava/lang/Object;Ljava/lang/Object;)Z",
          false);
      method.visitInsn(Opcodes.IRETURN);
      method.visitLabel(fallback);
      method.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      loadArguments(method, arguments);
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, RESOLVE, name + SUFFIX, descriptor, false);
      method.visitInsn(Opcodes.IRETURN);
      method.visitMaxs(0, 0);
      method.visitEnd();
    }

    private static void loadArguments(MethodVisitor method, Type[] arguments) {
      int slot = 1;
      for (Type argument : arguments) {
        method.visitVarInsn(argument.getOpcode(Opcodes.ILOAD), slot);
        slot += argument.getSize();
      }
    }
  }
}
