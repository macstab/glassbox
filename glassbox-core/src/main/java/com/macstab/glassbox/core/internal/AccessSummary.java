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
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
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
  private final String supertypes;
  private final boolean sealed;
  private final boolean marked;
  private final Map<String, Level> levels;
  private final Map<String, String> normalizedKeys;
  private final Map<String, List<Level>> normalized;

  private AccessSummary(
      String internalName,
      String supertypes,
      boolean sealed,
      boolean marked,
      Map<String, Level> levels,
      Map<String, String> normalizedKeys,
      Map<String, List<Level>> normalized) {
    this.internalName = internalName;
    this.simpleName = simpleName(internalName);
    this.supertypes = supertypes;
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
    String[] supertypes = {""};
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
                  // Never null: ClassReader passes an empty array for a class without interfaces.
                  String[] interfaces) {
                internalName[0] = name;
                put("class", "class", access);
                StringBuilder types =
                    new StringBuilder(superName == null ? "" : simpleName(superName));
                for (String type : interfaces) {
                  types.append(',').append(simpleName(type));
                }
                supertypes[0] = types.toString();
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
        internalName[0], supertypes[0], sealed[0], marked[0], result, normalizedKeys, normalized);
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
   * package: the simple class name, the supertypes and the member keys, without package names. It
   * is cheap and only narrows the candidates: an unrelated class of a library can have the same
   * name and members (a {@code Main} with a constructor and {@code main}), so a candidate is a
   * relocated copy only if its {@link #codeShape code} is the same too.
   *
   * @return the identity
   */
  public String relocationIdentity() {
    return simpleName + ":" + supertypes + "#" + String.join(",", normalized.keySet());
  }

  /**
   * Returns a fingerprint of the method bodies that a relocation keeps: every instruction, with the
   * classes it names stripped of their packages, and without constants, which a relocation may
   * rewrite. Opening a class changes no instruction, so its original, its opened copy and their
   * relocated copies share it; an unrelated class with the same members practically never does.
   *
   * @param bytes the class file
   * @return the fingerprint
   */
  public static String codeShape(byte[] bytes) {
    Map<String, StringBuilder> methods = new TreeMap<>();
    new ClassReader(bytes)
        .accept(
            new ClassVisitor(ClassScanner.API) {
              @Override
              public @Nullable MethodVisitor visitMethod(
                  int access,
                  String name,
                  String descriptor,
                  @Nullable String signature,
                  String @Nullable [] exceptions) {
                StringBuilder code = new StringBuilder();
                methods.put(name + normalize(descriptor), code);
                return new CodeShape(code);
              }
            },
            ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
    StringBuilder all = new StringBuilder();
    methods.forEach((method, code) -> all.append(method).append('{').append(code).append('}'));
    return all.toString();
  }

  /** Writes the instructions of one method body, as {@link #codeShape} describes. */
  private static final class CodeShape extends MethodVisitor {

    private final StringBuilder code;

    CodeShape(StringBuilder code) {
      super(ClassScanner.API);
      this.code = code;
    }

    private void op(int opcode, String... operands) {
      code.append(opcode);
      for (String operand : operands) {
        code.append(' ').append(operand);
      }
      code.append(';');
    }

    @Override
    public void visitInsn(int opcode) {
      op(opcode);
    }

    @Override
    public void visitIntInsn(int opcode, int operand) {
      op(opcode);
    }

    @Override
    public void visitVarInsn(int opcode, int varIndex) {
      op(opcode, Integer.toString(varIndex));
    }

    @Override
    public void visitTypeInsn(int opcode, String type) {
      op(opcode, typeName(type));
    }

    @Override
    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
      op(opcode, typeName(owner), name, normalize(descriptor));
    }

    @Override
    public void visitMethodInsn(
        int opcode, String owner, String name, String descriptor, boolean isInterface) {
      op(opcode, typeName(owner), name, normalize(descriptor));
    }

    @Override
    public void visitInvokeDynamicInsn(
        String name, String descriptor, Handle bootstrapMethodHandle, Object... arguments) {
      op(Opcodes.INVOKEDYNAMIC, name, normalize(descriptor));
    }

    @Override
    public void visitJumpInsn(int opcode, Label label) {
      op(opcode);
    }

    @Override
    public void visitLdcInsn(Object value) {
      op(Opcodes.LDC);
    }

    @Override
    public void visitIincInsn(int varIndex, int increment) {
      op(Opcodes.IINC, Integer.toString(varIndex));
    }

    @Override
    public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
      op(Opcodes.TABLESWITCH);
    }

    @Override
    public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
      op(Opcodes.LOOKUPSWITCH);
    }

    @Override
    public void visitMultiANewArrayInsn(String descriptor, int numDimensions) {
      op(Opcodes.MULTIANEWARRAY, normalize(descriptor));
    }

    /** An internal name or, for an array, a descriptor, without packages. */
    private static String typeName(String type) {
      return type.startsWith("[") ? normalize(type) : simpleName(type);
    }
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
