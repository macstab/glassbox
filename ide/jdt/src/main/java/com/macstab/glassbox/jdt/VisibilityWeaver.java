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
 * Wraps the visibility checks of the Eclipse compiler.
 *
 * <p>Each wrapped method, {@code canBeSeenBy(…)} and {@code SourceTypeBinding.isNestmateOf}, is
 * renamed to {@code <name>$glassbox} and replaced by a method that calls it and passes the result,
 * the binding and the last argument to {@link JdtHook}; the original code is not changed. If the
 * hooks were not published, the new method falls back to the renamed method's own result instead of
 * dereferencing the missing array, which needs one stack map frame, written by hand like {@link
 * ProblemWeaver}'s.
 *
 * <p>The woven class does not name {@code JdtHook}: in Eclipse and in the Java language server the
 * compiler is an OSGi bundle, whose class loader does not see the bootstrap class path. The class
 * gets the method handles of the hook instead, from the system properties, where the agent puts
 * them ({@link JdtHook#KEY}); method handles and system properties are visible everywhere.
 */
final class VisibilityWeaver {

  private static final String LOOKUP = "org/eclipse/jdt/internal/compiler/lookup/";
  private static final String SCOPE = "L" + LOOKUP + "Scope;";
  private static final String HOOKS = "glassbox$hooks";
  private static final String HANDLES = "[Ljava/lang/invoke/MethodHandle;";
  private static final String HANDLE = "java/lang/invoke/MethodHandle";

  /** Wrapped methods: class, then descriptor to the hook method. */
  private static final Map<String, Map<String, String>> TARGETS =
      Map.of(
          LOOKUP + "FieldBinding",
          Map.of(
              "(L" + LOOKUP + "TypeBinding;L" + LOOKUP + "InvocationSite;" + SCOPE + ")Z", "field"),
          LOOKUP + "MethodBinding",
          Map.of(
              "(L" + LOOKUP + "InvocationSite;" + SCOPE + ")Z",
              "method",
              "(L" + LOOKUP + "TypeBinding;L" + LOOKUP + "InvocationSite;" + SCOPE + ")Z",
              "method"),
          LOOKUP + "ReferenceBinding",
          Map.of(
              "(" + SCOPE + ")Z",
              "type",
              "(L" + LOOKUP + "ReferenceBinding;)Z",
              "nestmate",
              "(L" + LOOKUP + "ReferenceBinding;L" + LOOKUP + "ReferenceBinding;)Z",
              "memberType"),
          LOOKUP + "SourceTypeBinding",
          Map.of("(" + SCOPE + ")Z", "type", "(L" + LOOKUP + "ReferenceBinding;)Z", "nestmate"),
          LOOKUP + "BinaryTypeBinding",
          Map.of("(" + SCOPE + ")Z", "type"));

  private static final String SUFFIX = "$glassbox";

  private static final java.util.Set<String> WRAPPED =
      java.util.Set.of("canBeSeenBy", "isNestmateOf");

  private VisibilityWeaver() {}

  private static final String OPTIONS = "org/eclipse/jdt/internal/compiler/impl/CompilerOptions";

  /** Returns the woven class, or {@code null} if the class is not a target. */
  static byte @Nullable [] weave(String className, byte[] bytes) {
    if (OPTIONS.equals(className)) {
      return storeAnnotations(bytes);
    }
    Map<String, String> methods = TARGETS.get(className);
    if (methods == null) {
      return null;
    }
    ClassReader reader = new ClassReader(bytes);
    // Only maximum stack sizes are computed; frames of the original code are copied as they are.
    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
    reader.accept(new Wrapper(writer, className, methods), 0);
    return writer.toByteArray();
  }

  /**
   * The compiler keeps annotations on bindings only with {@code storeAnnotations}, which is off
   * unless annotation processing runs. GlassBox reads {@code @GlassBox} and {@code @GlassBoxFor}
   * from the bindings, so the option is switched on after every change of the options. The
   * generated class files do not depend on it.
   */
  private static byte[] storeAnnotations(byte[] bytes) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
    reader.accept(
        new ClassVisitor(Opcodes.ASM9, writer) {
          @Override
          public MethodVisitor visitMethod(
              int access,
              String name,
              String descriptor,
              @Nullable String signature,
              String @Nullable [] exceptions) {
            MethodVisitor next = super.visitMethod(access, name, descriptor, signature, exceptions);
            if (!name.equals("set") && !name.equals("resetDefaults")) {
              return next;
            }
            return new MethodVisitor(Opcodes.ASM9, next) {
              @Override
              public void visitInsn(int opcode) {
                if (opcode == Opcodes.RETURN) {
                  super.visitVarInsn(Opcodes.ALOAD, 0);
                  super.visitInsn(Opcodes.ICONST_1);
                  super.visitFieldInsn(Opcodes.PUTFIELD, OPTIONS, "storeAnnotations", "Z");
                }
                super.visitInsn(opcode);
              }
            };
          }
        },
        0);
    return writer.toByteArray();
  }

  private static final class Wrapper extends ClassVisitor {
    private final String owner;
    private final Map<String, String> methods;
    private boolean initializer;

    Wrapper(ClassVisitor next, String owner, Map<String, String> methods) {
      super(Opcodes.ASM9, next);
      this.owner = owner;
      this.methods = methods;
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

    /** {@code glassbox$hooks = (MethodHandle[]) System.getProperties().get(JdtHook.KEY)}. */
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
      method.visitFieldInsn(Opcodes.PUTSTATIC, owner, HOOKS, HANDLES);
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
      String hook = WRAPPED.contains(name) ? methods.get(descriptor) : null;
      if (hook == null || !hookMatches(name, hook) || (access & Opcodes.ACC_ABSTRACT) != 0) {
        return super.visitMethod(access, name, descriptor, signature, exceptions);
      }
      writeWrapper(access, name, descriptor, signature, exceptions, hook);
      int renamed =
          (access & ~(Opcodes.ACC_PUBLIC | Opcodes.ACC_PROTECTED | Opcodes.ACC_FINAL))
              | Opcodes.ACC_PRIVATE;
      return super.visitMethod(renamed, name + SUFFIX, descriptor, signature, exceptions);
    }

    private static boolean hookMatches(String name, String hook) {
      return name.equals("isNestmateOf") == hook.equals("nestmate");
    }

    private void writeWrapper(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions,
        String hook) {
      MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
      method.visitCode();
      Type[] arguments = Type.getArgumentTypes(descriptor);
      // If the hooks were not published (the agent's system property is missing), fall back to
      // the original result instead of dereferencing a null array.
      Label fallback = new Label();
      method.visitFieldInsn(Opcodes.GETSTATIC, owner, HOOKS, HANDLES);
      method.visitJumpInsn(Opcodes.IFNULL, fallback);
      // glassbox$hooks[hook].invokeExact(original(...), this, last)
      method.visitFieldInsn(Opcodes.GETSTATIC, owner, HOOKS, HANDLES);
      method.visitLdcInsn(JdtHook.HOOKS.indexOf(hook));
      method.visitInsn(Opcodes.AALOAD);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      for (int i = 0; i < arguments.length; i++) {
        method.visitVarInsn(Opcodes.ALOAD, i + 1);
      }
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, owner, name + SUFFIX, descriptor, false);
      // The scope (for isNestmateOf: the other type; for a member type: the invoking type) is
      // always the last argument.
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitVarInsn(Opcodes.ALOAD, arguments.length);
      method.visitMethodInsn(
          Opcodes.INVOKEVIRTUAL,
          HANDLE,
          "invokeExact",
          "(ZLjava/lang/Object;Ljava/lang/Object;)Z",
          false);
      method.visitInsn(Opcodes.IRETURN);
      method.visitLabel(fallback);
      method.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      for (int i = 0; i < arguments.length; i++) {
        method.visitVarInsn(Opcodes.ALOAD, i + 1);
      }
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, owner, name + SUFFIX, descriptor, false);
      method.visitInsn(Opcodes.IRETURN);
      method.visitMaxs(0, 0);
      method.visitEnd();
    }
  }
}
