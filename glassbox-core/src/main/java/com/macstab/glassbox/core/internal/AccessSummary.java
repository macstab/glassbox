/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.Map;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;

import com.macstab.glassbox.rules.Visibility;

/** The visibility of a class, its {@code InnerClasses} entries, fields and methods. */
public final class AccessSummary {

  private final Map<String, Visibility> visibilities;

  private AccessSummary(Map<String, Visibility> visibilities) {
    this.visibilities = visibilities;
  }

  /**
   * Reads the visibilities of a class file.
   *
   * @param bytes the class file
   * @return the summary
   */
  public static AccessSummary of(byte[] bytes) {
    Map<String, Visibility> result = new TreeMap<>();
    new ClassReader(bytes)
        .accept(
            new ClassVisitor(ClassScanner.API) {
              @Override
              public void visit(
                  int version,
                  int access,
                  String name,
                  @Nullable String signature,
                  @Nullable String superName,
                  String @Nullable [] interfaces) {
                result.put("class", Visibility.ofAccess(access));
              }

              @Override
              public void visitInnerClass(
                  String name, @Nullable String outerName, @Nullable String innerName, int access) {
                result.put("inner " + name, Visibility.ofAccess(access));
              }

              @Override
              public @Nullable FieldVisitor visitField(
                  int access,
                  String name,
                  String descriptor,
                  @Nullable String signature,
                  @Nullable Object value) {
                result.put("field " + name + " " + descriptor, Visibility.ofAccess(access));
                return null;
              }

              @Override
              public @Nullable MethodVisitor visitMethod(
                  int access,
                  String name,
                  String descriptor,
                  @Nullable String signature,
                  String @Nullable [] exceptions) {
                result.put("method " + name + descriptor, Visibility.ofAccess(access));
                return null;
              }
            },
            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    return new AccessSummary(result);
  }

  /**
   * Tells whether any element is more visible here than in another summary of the same class.
   *
   * @param original the summary of the compiler output
   * @return {@code true} if an element was widened
   */
  public boolean widens(AccessSummary original) {
    for (Map.Entry<String, Visibility> entry : visibilities.entrySet()) {
      Visibility before = original.visibilities.get(entry.getKey());
      if (before != null && entry.getValue().isWiderThan(before)) {
        return true;
      }
    }
    return false;
  }
}
