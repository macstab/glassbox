/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.SortedSet;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.ModuleVisitor;

/**
 * Exports the packages with opened elements from the module descriptor of the copy, so test modules
 * that only read the module (blackbox tests) see them too. A package exported only to some modules
 * is exported to all; every other part of the descriptor stays.
 */
public final class ModuleExports {

  private ModuleExports() {}

  /**
   * Tells whether a file of the output is a module descriptor, also in a multi-release layout.
   *
   * @param relativePath the path inside the output
   * @return {@code true} for {@code module-info.class} at the root or below {@code
   *     META-INF/versions/<n>/}
   */
  public static boolean isDescriptor(String relativePath) {
    return relativePath.equals("module-info.class")
        || relativePath.matches("META-INF/versions/\\d+/module-info\\.class");
  }

  /**
   * Adds the exports.
   *
   * @param bytes the module descriptor
   * @param packages the packages to export, as internal names
   * @return the new descriptor, or the original bytes if all packages are exported already
   */
  public static byte[] export(byte[] bytes, SortedSet<String> packages) {
    ClassReader reader = new ClassReader(bytes);
    Set<String> exported = new LinkedHashSet<>();
    boolean[] changed = {false};
    ClassWriter writer = new ClassWriter(0);
    reader.accept(
        new ClassVisitor(ClassScanner.API, writer) {
          @Override
          public @Nullable ModuleVisitor visitModule(
              String name, int access, @Nullable String version) {
            ModuleVisitor next = super.visitModule(name, access, version);
            return new ModuleVisitor(ClassScanner.API, next) {
              @Override
              public void visitExport(String packaze, int access, String @Nullable ... modules) {
                exported.add(packaze);
                if (modules != null && modules.length > 0 && packages.contains(packaze)) {
                  changed[0] = true;
                  super.visitExport(packaze, access);
                } else {
                  super.visitExport(packaze, access, modules);
                }
              }

              @Override
              public void visitEnd() {
                for (String packaze : packages) {
                  if (!exported.contains(packaze)) {
                    changed[0] = true;
                    super.visitExport(packaze, 0);
                  }
                }
                super.visitEnd();
              }
            };
          }
        },
        0);
    return changed[0] ? writer.toByteArray() : bytes;
  }
}
