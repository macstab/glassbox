/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.jspecify.annotations.Nullable;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.macstab.glassbox.rules.Visibility;

/**
 * The visibility and the {@code final} modifier of a class, its {@code InnerClasses} entries,
 * fields and methods, and whether the class is sealed ({@code PermittedSubclasses}). Dropping
 * {@code final} or the sealing grants more access just like a wider visibility.
 *
 * <p>{@link #widens} compares the full member descriptors, so overloads that differ only in the
 * package of a parameter ({@code m(a.Foo)} and {@code m(b.Foo)}) stay apart. Only {@link
 * #relocationIdentity()} and {@link #widensRelocated} use descriptors with package names stripped
 * to the simple class name (for example {@code Lcom/acme/Foo;} becomes {@code LFoo;}), so the same
 * class relocated to another package produces the same keys.
 */
public final class AccessSummary {

  private final String internalName;
  private final String simpleName;
  private final boolean sealed;
  private final boolean marked;
  private final Map<String, Level> levels;
  private final Map<String, String> normalizedKeys;
  private final Map<String, List<Level>> normalized;

  private AccessSummary(
      String internalName,
      boolean sealed,
      boolean marked,
      Map<String, Level> levels,
      Map<String, String> normalizedKeys,
      Map<String, List<Level>> normalized) {
    this.internalName = internalName;
    this.simpleName = simpleName(internalName);
    this.sealed = sealed;
    this.marked = marked;
    this.levels = levels;
    this.normalizedKeys = normalizedKeys;
    this.normalized = normalized;
  }

  /** The visibility and finality of one element; ordered so a narrower element sorts first. */
  private record Level(Visibility visibility, boolean isFinal) implements Comparable<Level> {

    static Level ofAccess(int access) {
      return new Level(Visibility.ofAccess(access), (access & Opcodes.ACC_FINAL) != 0);
    }

    boolean isWiderThan(Level before) {
      return visibility.isWiderThan(before.visibility) || (before.isFinal && !isFinal);
    }

    @Override
    public int compareTo(Level other) {
      int byVisibility = visibility.compareTo(other.visibility);
      return byVisibility != 0 ? byVisibility : Boolean.compare(other.isFinal, isFinal);
    }
  }

  /**
   * Reads the visibilities of a class file.
   *
   * @param bytes the class file
   * @return the summary
   */
  public static AccessSummary of(byte[] bytes) {
    Map<String, Level> result = new TreeMap<>();
    Map<String, List<Level>> normalized = new TreeMap<>();
    Map<String, String> normalizedKeys = new TreeMap<>();
    String[] internalName = new String[1];
    boolean[] sealed = new boolean[1];
    boolean[] marked = new boolean[1];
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
                internalName[0] = name;
                put("class", "class", access);
              }

              @Override
              public @Nullable AnnotationVisitor visitAnnotation(
                  String descriptor, boolean visible) {
                marked[0] |= OpenedMarker.isMarker(descriptor, visible);
                return null;
              }

              @Override
              public void visitPermittedSubclass(String permittedSubclass) {
                sealed[0] = true;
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
                Level level = Level.ofAccess(access);
                result.put(key, level);
                normalizedKeys.put(key, normalizedKey);
                normalized.computeIfAbsent(normalizedKey, k -> new ArrayList<>()).add(level);
              }
            },
            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    normalized.values().forEach(list -> list.sort(null));
    return new AccessSummary(
        internalName[0], sealed[0], marked[0], result, normalizedKeys, normalized);
  }

  /**
   * Tells whether any element grants more access here than in another summary of the same class:
   * more visible, no longer {@code final}, or a class that lost its {@code PermittedSubclasses}.
   *
   * @param original the summary of the compiler output
   * @return {@code true} if an element was widened
   */
  public boolean widens(AccessSummary original) {
    if (original.sealed && !sealed) {
      return true;
    }
    for (Map.Entry<String, Level> entry : levels.entrySet()) {
      Level before = original.levels.get(entry.getKey());
      if (before != null && entry.getValue().isWiderThan(before)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Tells whether any element grants more access here than in a copy of the same class relocated to
   * another package. A member is first compared with the member of the same full key. Only members
   * without one, whose descriptors a relocation rewrote, are compared without package names; they
   * collapse into one key per name and simple types, and are compared only when both classes have
   * the same number of them, narrowest first, so a widened one is found whichever of them it was. A
   * class that lost one of two overloads that differ only in a package is therefore not mistaken
   * for a widened one.
   *
   * @param original the summary of the relocated original
   * @return {@code true} if an element was widened
   */
  public boolean widensRelocated(AccessSummary original) {
    if (original.sealed && !sealed) {
      return true;
    }
    for (Map.Entry<String, Level> entry : levels.entrySet()) {
      Level before = original.levels.get(entry.getKey());
      if (before != null && entry.getValue().isWiderThan(before)) {
        return true;
      }
    }
    Map<String, List<Level>> unmatchedNow = unmatchedBy(this, original);
    Map<String, List<Level>> unmatchedBefore = unmatchedBy(original, this);
    for (Map.Entry<String, List<Level>> entry : unmatchedNow.entrySet()) {
      List<Level> before = unmatchedBefore.get(entry.getKey());
      List<Level> now = entry.getValue();
      if (before == null || before.size() != now.size()) {
        continue;
      }
      now.sort(null);
      before.sort(null);
      for (int i = 0; i < now.size(); i++) {
        if (now.get(i).isWiderThan(before.get(i))) {
          return true;
        }
      }
    }
    return false;
  }

  /** The members of {@code summary} that have no member of the same full key in {@code other}. */
  private static Map<String, List<Level>> unmatchedBy(AccessSummary summary, AccessSummary other) {
    Map<String, List<Level>> result = new TreeMap<>();
    for (Map.Entry<String, Level> entry : summary.levels.entrySet()) {
      if (!other.levels.containsKey(entry.getKey())) {
        result
            .computeIfAbsent(summary.normalizedKeys.get(entry.getKey()), k -> new ArrayList<>())
            .add(entry.getValue());
      }
    }
    return result;
  }

  /**
   * Tells whether the class carries the {@link OpenedMarker}: GlassBox opened it.
   *
   * @return {@code true} for an opened copy
   */
  public boolean isMarkedOpened() {
    return marked;
  }

  /**
   * Returns the internal name of the class.
   *
   * @return the internal name, for example {@code com/acme/Calc}
   */
  public String internalName() {
    return internalName;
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
