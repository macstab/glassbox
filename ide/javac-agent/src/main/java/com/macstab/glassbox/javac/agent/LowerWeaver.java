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
 * an accessor in an enclosing subclass of the declaring class. {@code Lower.accessClass} finds that
 * class by walking from the current class outwards. An access that only GlassBox allows has none:
 * the test class is no subclass, the walk leaves the outermost class, and javac fails with a {@link
 * NullPointerException}. Such an access needs no accessor, because the member is opened in the
 * classes the test runs against; the new method repeats the walk of {@code accessClass} and answers
 * {@code false} if it ends without a class, and keeps javac's answer for every other access.
 *
 * <p>The original method is renamed to {@code needsProtectedAccess$glassbox}; the code of {@code
 * Lower} is not changed. The new method has loops, so it writes its stack map frames itself.
 */
final class LowerWeaver {

  private static final String LOWER = "com/sun/tools/javac/comp/Lower";
  private static final String SYMBOL = "com/sun/tools/javac/code/Symbol";
  private static final String TREE = "com/sun/tools/javac/tree/JCTree";
  private static final String NAME = "needsProtectedAccess";
  private static final String DESCRIPTOR = "(L" + SYMBOL + ";L" + TREE + ";)Z";
  private static final String METHOD = NAME + DESCRIPTOR;
  private static final String CLASS_SYMBOL = SYMBOL + "$ClassSymbol";
  private static final String TYPE_SYMBOL = SYMBOL + "$TypeSymbol";
  private static final String TYPES = "com/sun/tools/javac/code/Types";
  private static final String TAG = TREE + "$Tag";
  private static final String IS_SUB_CLASS = "(L" + SYMBOL + ";L" + TYPES + ";)Z";
  private static final String ENCL_CLASS = "()L" + CLASS_SYMBOL + ";";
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
     * <pre>{@code
     * if (!needsProtectedAccess$glassbox(sym, tree)) return false;
     * ClassSymbol c = currentClass;
     * if (tree.hasTag(SELECT) && (sym.flags() & STATIC) == 0) {
     *   Symbol qualifier = ((JCFieldAccess) tree).selected.type.tsym;
     *   while (c != null && !qualifier.isSubClass(c, types)) c = c.owner.enclClass();
     * } else {
     *   while (c != null && !c.isSubClass(sym.owner, types)) c = c.owner.enclClass();
     * }
     * return c != null;
     * }</pre>
     *
     * The loops are those of {@code accessClass}, which has no {@code c != null}.
     */
    private void writeWrapper(
        int access, @Nullable String signature, String @Nullable [] exceptions) {
      MethodVisitor method = super.visitMethod(access, NAME, DESCRIPTOR, signature, exceptions);
      method.visitCode();
      Label selected = new Label();
      Label ownerLoop = new Label();
      Label end = new Label();
      Label direct = new Label();
      Label qualifierLoop = new Label();
      Object[] entry = {LOWER, SYMBOL, TREE};
      Object[] withClass = {LOWER, SYMBOL, TREE, CLASS_SYMBOL};
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitVarInsn(Opcodes.ALOAD, 2);
      method.visitMethodInsn(Opcodes.INVOKESPECIAL, LOWER, NAME + SUFFIX, DESCRIPTOR, false);
      method.visitJumpInsn(Opcodes.IFEQ, direct);
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitFieldInsn(Opcodes.GETFIELD, LOWER, "currentClass", "L" + CLASS_SYMBOL + ";");
      method.visitVarInsn(Opcodes.ASTORE, 3);
      // A qualified access to an instance member walks by the qualifier's type.
      method.visitVarInsn(Opcodes.ALOAD, 2);
      method.visitFieldInsn(Opcodes.GETSTATIC, TAG, "SELECT", "L" + TAG + ";");
      method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, TREE, "hasTag", "(L" + TAG + ";)Z", false);
      method.visitJumpInsn(Opcodes.IFEQ, ownerLoop);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, SYMBOL, "flags", "()J", false);
      method.visitLdcInsn(8L);
      method.visitInsn(Opcodes.LAND);
      method.visitInsn(Opcodes.LCONST_0);
      method.visitInsn(Opcodes.LCMP);
      method.visitJumpInsn(Opcodes.IFNE, ownerLoop);
      method.visitVarInsn(Opcodes.ALOAD, 2);
      method.visitTypeInsn(Opcodes.CHECKCAST, TREE + "$JCFieldAccess");
      method.visitFieldInsn(
          Opcodes.GETFIELD, TREE + "$JCFieldAccess", "selected", "L" + TREE + "$JCExpression;");
      method.visitFieldInsn(Opcodes.GETFIELD, TREE, "type", "Lcom/sun/tools/javac/code/Type;");
      method.visitFieldInsn(
          Opcodes.GETFIELD, "com/sun/tools/javac/code/Type", "tsym", "L" + TYPE_SYMBOL + ";");
      method.visitVarInsn(Opcodes.ASTORE, 4);
      method.visitLabel(qualifierLoop);
      method.visitFrame(
          Opcodes.F_FULL,
          5,
          new Object[] {LOWER, SYMBOL, TREE, CLASS_SYMBOL, TYPE_SYMBOL},
          0,
          null);
      method.visitVarInsn(Opcodes.ALOAD, 3);
      method.visitJumpInsn(Opcodes.IFNULL, end);
      method.visitVarInsn(Opcodes.ALOAD, 4);
      method.visitVarInsn(Opcodes.ALOAD, 3);
      loadTypes(method);
      method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, SYMBOL, "isSubClass", IS_SUB_CLASS, false);
      method.visitJumpInsn(Opcodes.IFNE, end);
      outwards(method);
      method.visitJumpInsn(Opcodes.GOTO, qualifierLoop);
      // Any other access walks by the declaring class.
      method.visitLabel(ownerLoop);
      method.visitFrame(Opcodes.F_FULL, 4, withClass, 0, null);
      method.visitVarInsn(Opcodes.ALOAD, 3);
      method.visitJumpInsn(Opcodes.IFNULL, end);
      method.visitVarInsn(Opcodes.ALOAD, 3);
      method.visitVarInsn(Opcodes.ALOAD, 1);
      method.visitFieldInsn(Opcodes.GETFIELD, SYMBOL, "owner", "L" + SYMBOL + ";");
      loadTypes(method);
      method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, SYMBOL, "isSubClass", IS_SUB_CLASS, false);
      method.visitJumpInsn(Opcodes.IFNE, end);
      outwards(method);
      method.visitJumpInsn(Opcodes.GOTO, ownerLoop);
      method.visitLabel(end);
      method.visitFrame(Opcodes.F_FULL, 4, withClass, 0, null);
      method.visitVarInsn(Opcodes.ALOAD, 3);
      method.visitJumpInsn(Opcodes.IFNULL, direct);
      method.visitInsn(Opcodes.ICONST_1);
      method.visitInsn(Opcodes.IRETURN);
      method.visitLabel(direct);
      method.visitFrame(Opcodes.F_FULL, 3, entry, 0, null);
      method.visitInsn(Opcodes.ICONST_0);
      method.visitInsn(Opcodes.IRETURN);
      method.visitMaxs(0, 0);
      method.visitEnd();
    }

    private static void loadTypes(MethodVisitor method) {
      method.visitVarInsn(Opcodes.ALOAD, 0);
      method.visitFieldInsn(Opcodes.GETFIELD, LOWER, "types", "L" + TYPES + ";");
    }

    /** {@code c = c.owner.enclClass();} */
    private static void outwards(MethodVisitor method) {
      method.visitVarInsn(Opcodes.ALOAD, 3);
      method.visitFieldInsn(Opcodes.GETFIELD, SYMBOL, "owner", "L" + SYMBOL + ";");
      method.visitMethodInsn(Opcodes.INVOKEVIRTUAL, SYMBOL, "enclClass", ENCL_CLASS, false);
      method.visitVarInsn(Opcodes.ASTORE, 3);
    }
  }
}
