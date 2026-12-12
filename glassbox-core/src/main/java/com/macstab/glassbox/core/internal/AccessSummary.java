/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.ArrayList;
import java.util.List;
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
 * <p>{@link #widens} compares the full member descriptors, so overloads that differ only in the
 * package of a parameter ({@code m(a.Foo)} and {@code m(b.Foo)}) stay apart. Only {@link
 * #relocationIdentity()} and {@link #widensRelocated} use descriptors with package names stripped
 * to the simple class name (for example {@code Lcom/acme/Foo;} becomes {@code LFoo;}), so the same
 * class relocated to another package produces the same keys.
 */
public final class AccessSummary {

  private final String simpleName;
  private final Map<String, Visibility> visibilities;
  private final Map<String, List<Visibility>> normalized;

  private AccessSummary(
      String simpleName,
      Map<String, Visibility> visibilities,
      Map<String, List<Visibility>> normalized) {
    this.simpleName = simpleName;
    this.visibilities = visibilities;
    this.normalized = normalized;
  }

  /**
   * Reads the visibilities of a class file.
   *
   * @param bytes the class file
   * @return the summary
   */
  public static AccessSummary of(byte[] bytes) {
    Map<String, Visibility> result = new TreeMap<>();
    Map<String, List<Visibility>> normalized = new TreeMap<>();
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
                put("class", "class", access);
              }

              @Override
              public void visitInnerClass(
                  String name, @Nullable String outerName, @Nullable String innerName, int access) {
                put("inner " + name, "inner " + simpleName(name), access);
              }

              @Override
              public @Nullable FieldVisitor visitField(
                  int access,
                  String name,
                  String descriptor,
                  @Nullable String signature,
                  @Nullable Object value) {
                put(
                    "field " + name + " " + descriptor,
                    "field " + name + " " + normalize(descriptor),
                    access);
                return null;
              }

              @Override
              public @Nullable MethodVisitor visitMethod(
                  int access,
                  String name,
                  String descriptor,
                  @Nullable String signature,
                  String @Nullable [] exceptions) {
                put(
                    "method " + name + descriptor,
                    "method " + name + normalize(descriptor),
                    access);
                return null;
              }

              private void put(String key, String normalizedKey, int access) {
                Visibility visibility = Visibility.ofAccess(access);
                result.put(key, visibility);
                normalized.computeIfAbsent(normalizedKey, k -> new ArrayList<>()).add(visibility);
              }
            },
            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    normalized.values().forEach(list -> list.sort(null));
    return new AccessSummary(simpleName[0], result, normalized);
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
   * Tells whether any element is more visible here than in a copy of the same class relocated to
   * another package. Members are compared without package names, so overloads that differ only in a
   * package collapse into one key; the visibilities of such a key are then compared in order,
   * smallest first, and a widened one is found whichever of them it was.
   *
   * @param original the summary of the relocated original
   * @return {@code true} if an element was widened
   */
  public boolean widensRelocated(AccessSummary original) {
    for (Map.Entry<String, List<Visibility>> entry : normalized.entrySet()) {
      List<Visibility> before = original.normalized.get(entry.getKey());
      if (before == null) {
        continue;
      }
      List<Visibility> now = entry.getValue();
      for (int i = 0; i < Math.min(now.size(), before.size()); i++) {
        if (now.get(i).isWiderThan(before.get(i))) {
          return true;
        }
      }
    }
    return false;
  }

  /**
   * Returns an identity that two class files share when one is the other relocated to a different
   * package: the simple class name plus the member keys without package names. Two unrelated
   * classes with the same simple name practically never share the same fields and methods too, so
   * this stays specific enough to avoid false matches.
   *
   * @return the identity
   */
  public String relocationIdentity() {
    return simpleName + "#" + String.join(",", normalized.keySet());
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
