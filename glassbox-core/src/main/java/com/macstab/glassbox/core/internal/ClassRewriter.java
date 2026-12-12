/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;

/**
 * Pass 2: rewrites the access flags of one class file.
 *
 * <p>The writer is created from the reader without {@code COMPUTE_FRAMES} or {@code COMPUTE_MAXS},
 * so the code and the {@code StackMapTable} are copied unchanged. Access flags of the class, its
 * {@code InnerClasses} entries, fields and methods differ, a class opened with {@code unseal =
 * true} loses its {@code PermittedSubclasses} attribute, and every rewritten class gains the
 * invisible {@link OpenedMarker} annotation that lets the leak check recognise it.
 */
public final class ClassRewriter {

  private ClassRewriter() {}

  /**
   * Applies the plan to a class file.
   *
   * @param bytes the original class file
   * @param plan the planned changes
   * @return the rewritten class file
   */
  public static byte[] rewrite(byte[] bytes, Plan plan) {
    ClassReader reader = new ClassReader(bytes);
    ClassWriter writer = new ClassWriter(reader, 0);
    reader.accept(new AccessVisitor(writer, plan), 0);
    return writer.toByteArray();
  }

  private static final class AccessVisitor extends ClassVisitor {
    private final Plan plan;
    private String className = "";
    private boolean marked;

    AccessVisitor(ClassVisitor next, Plan plan) {
      super(ClassScanner.API, next);
      this.plan = plan;
    }

    @Override
    public void visit(
        int version,
        int access,
        String name,
        @Nullable String signature,
        @Nullable String superName,
        String @Nullable [] interfaces) {
      className = name;
      int newAccess =
          plan.type(name)
              .map(change -> ElementFactory.classAccess(access, change.target()))
              .orElse(access);
      super.visit(version, newAccess, name, signature, superName, interfaces);
    }

    @Override
    public @Nullable AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
      marked |= OpenedMarker.isMarker(descriptor, visible);
      return super.visitAnnotation(descriptor, visible);
    }

    @Override
    public void visitEnd() {
      if (!marked) {
        super.visitAnnotation(OpenedMarker.DESCRIPTOR, false).visitEnd();
      }
      super.visitEnd();
    }

    @Override
    public void visitPermittedSubclass(String permittedSubclass) {
      if (!plan.isUnsealed(className)) {
        super.visitPermittedSubclass(permittedSubclass);
      }
    }

    @Override
    public void visitInnerClass(
        String name, @Nullable String outerName, @Nullable String innerName, int access) {
      int newAccess = plan.type(name).map(change -> change.target().applyTo(access)).orElse(access);
      super.visitInnerClass(name, outerName, innerName, newAccess);
    }

    @Override
    public FieldVisitor visitField(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        @Nullable Object value) {
      int newAccess =
          plan.field(new Plan.MemberKey(className, name, descriptor))
              .map(change -> change.target().applyTo(access))
              .orElse(access);
      return super.visitField(newAccess, name, descriptor, signature, value);
    }

    @Override
    public MethodVisitor visitMethod(
        int access,
        String name,
        String descriptor,
        @Nullable String signature,
        String @Nullable [] exceptions) {
      int newAccess =
          plan.method(new Plan.MemberKey(className, name, descriptor))
              .map(change -> change.target().applyTo(access))
              .orElse(access);
      return super.visitMethod(newAccess, name, descriptor, signature, exceptions);
    }
  }
}
