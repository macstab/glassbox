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

/**
 * The visibility of a class, its {@code InnerClasses} entries, fields and methods.
 *
 * <p>Member keys use descriptors with package names stripped to the simple class name (for example
 * {@code Lcom/acme/Foo;} becomes {@code LFoo;}), so the same class relocated to another package
 * produces the same keys. {@link #relocationIdentity()} builds on this to recognize a relocated
 * copy of a class.
 */
public final class AccessSummary {

  private final String simpleName;
  private final Map<String, Visibility> visibilities;

  private AccessSummary(String simpleName, Map<String, Visibility> visibilities) {
    this.simpleName = simpleName;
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
    String[] simpleName = new String[1];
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
                simpleName[0] = simpleName(name);
                result.put("class", Visibility.ofAccess(access));
              }

              @Override
              public void visitInnerClass(
                  String name, @Nullable String outerName, @Nullable String innerName, int access) {
                result.put("inner " + simpleName(name), Visibility.ofAccess(access));
              }

              @Override
              public @Nullable FieldVisitor visitField(
                  int access,
                  String name,
                  String descriptor,
                  @Nullable String signature,
                  @Nullable Object value) {
                result.put(
                    "field " + name + " " + normalize(descriptor), Visibility.ofAccess(access));
                return null;
              }

              @Override
              public @Nullable MethodVisitor visitMethod(
                  int access,
                  String name,
                  String descriptor,
                  @Nullable String signature,
                  String @Nullable [] exceptions) {
                result.put("method " + name + normalize(descriptor), Visibility.ofAccess(access));
                return null;
              }
            },
            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    return new AccessSummary(simpleName[0], result);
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

  /**
   * Returns an identity that two class files share when one is the other relocated to a different
   * package: the simple class name plus the member keys of {@link #widens}, which already ignore
   * package names. Two unrelated classes with the same simple name practically never share the same
   * fields and methods too, so this stays specific enough to avoid false matches.
   *
   * @return the identity
   */
  public String relocationIdentity() {
    return simpleName + "#" + String.join(",", visibilities.keySet());
  }

  private static String simpleName(String internalName) {
    int slash = internalName.lastIndexOf('/');
    return slash < 0 ? internalName : internalName.substring(slash + 1);
  }

  /**
   * Strips package names from the class-type references of a descriptor, for example {@code
   * (Lcom/acme/Foo;)Lcom/acme/Bar;} becomes {@code (LFoo;)LBar;}.
   */
  private static String normalize(String descriptor) {
    StringBuilder result = new StringBuilder(descriptor.length());
    int i = 0;
    while (i < descriptor.length()) {
      char c = descriptor.charAt(i);
      if (c == 'L') {
        int end = descriptor.indexOf(';', i);
        result.append('L').append(simpleName(descriptor.substring(i + 1, end))).append(';');
        i = end + 1;
      } else {
        result.append(c);
        i++;
      }
    }
    return result.toString();
  }
}
