/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InnerClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.util.CheckClassAdapter;

/** Reads class files with the ASM tree API for assertions. */
final class Bytecode {

  private final ClassNode node;

  private Bytecode(ClassNode node) {
    this.node = node;
  }

  static Bytecode of(Path classes, String internalName) {
    try {
      ClassNode node = new ClassNode();
      new ClassReader(Files.readAllBytes(classes.resolve(internalName + ".class"))).accept(node, 0);
      return new Bytecode(node);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Verifies a class file with ASM's checker; returns the problems, empty if valid. */
  static String verify(byte[] bytes) {
    StringWriter out = new StringWriter();
    CheckClassAdapter.verify(new ClassReader(bytes), false, new PrintWriter(out));
    return out.toString();
  }

  int access() {
    return node.access;
  }

  int fieldAccess(String name) {
    return field(name).access;
  }

  FieldNode field(String name) {
    return node.fields.stream()
        .filter(f -> f.name.equals(name))
        .findFirst()
        .orElseThrow(() -> new AssertionError("No field " + name + " in " + node.name));
  }

  int methodAccess(String name, String descriptor) {
    return method(name, descriptor).access;
  }

  MethodNode method(String name, String descriptor) {
    return node.methods.stream()
        .filter(m -> m.name.equals(name) && m.desc.equals(descriptor))
        .findFirst()
        .orElseThrow(
            () -> new AssertionError("No method " + name + descriptor + " in " + node.name));
  }

  Optional<Integer> innerClassAccess(String nestedInternalName) {
    return node.innerClasses.stream()
        .filter(entry -> entry.name.equals(nestedInternalName))
        .map(entry -> entry.access)
        .findFirst();
  }

  List<InnerClassNode> innerClasses() {
    return node.innerClasses;
  }

  List<String> permittedSubclasses() {
    return node.permittedSubclasses == null ? List.of() : node.permittedSubclasses;
  }

  String nestHost() {
    return node.nestHostClass;
  }

  List<String> nestMembers() {
    return node.nestMembers == null ? List.of() : node.nestMembers;
  }

  static boolean isPublic(int access) {
    return (access & Opcodes.ACC_PUBLIC) != 0;
  }

  static boolean isPrivate(int access) {
    return (access & Opcodes.ACC_PRIVATE) != 0;
  }

  static boolean isProtected(int access) {
    return (access & Opcodes.ACC_PROTECTED) != 0;
  }

  static boolean isPackagePrivate(int access) {
    return (access & (Opcodes.ACC_PUBLIC | Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) == 0;
  }
}
