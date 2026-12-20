/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Tells whether the inputs of an archive task hold something GlassBox wrote: a file under its own
 * build directory, or a copy of an opened class somewhere else ({@code Sync} or {@code Copy} to a
 * staging directory the archive packs). Decides whether an archive {@code LeakVerifier} cannot read
 * (a tar) can hold what it would have to look for.
 */
final class ArchiveInputs {

  private ArchiveInputs() {}

  /**
   * Whether any input but the policy, which every archive task has, is a file GlassBox wrote or an
   * exact copy of an opened class.
   *
   * @param inputs the files of the archive task's inputs
   * @param glassbox GlassBox's build directory
   * @param policy the policy file
   * @param originalDirectories the directories holding the original classes
   * @param openedDirectories the directories holding the opened classes
   * @return {@code true} if something GlassBox wrote may have gone into the archive
   */
  static boolean packsGlassBoxFiles(
      Collection<File> inputs,
      Path glassbox,
      Path policy,
      Collection<Path> originalDirectories,
      Collection<Path> openedDirectories) {
    List<Path> files = inputs.stream().map(File::toPath).toList();
    if (files.stream().anyMatch(file -> file.startsWith(glassbox) && !file.equals(policy))) {
      return true;
    }
    List<Path> classes =
        files.stream()
            .filter(file -> !file.startsWith(glassbox))
            .filter(file -> file.getFileName().toString().endsWith(".class"))
            .filter(Files::isRegularFile)
            .toList();
    return !classes.isEmpty()
        && copiesAnOpenedClass(classes, originalDirectories, openedDirectories);
  }

  /**
   * Only a class that differs from the original at the same relative path is opened, as {@code
   * LeakVerifier} counts it: the transformer copies every untouched class byte for byte, and an
   * archive of those packs no opened class.
   */
  private static boolean copiesAnOpenedClass(
      List<Path> classes, Collection<Path> originalDirectories, Collection<Path> directories) {
    Map<String, Set<ByteBuffer>> originals = new HashMap<>();
    for (Path directory : originalDirectories) {
      classesOf(directory)
          .forEach(
              (name, bytes) -> originals.computeIfAbsent(name, k -> new HashSet<>()).add(bytes));
    }
    Set<ByteBuffer> opened = new HashSet<>();
    for (Path directory : directories) {
      classesOf(directory)
          .forEach((name, bytes) -> {
            Set<ByteBuffer> before = originals.get(name);
            if (before != null && !before.contains(bytes)) {
              opened.add(bytes);
            }
          });
    }
    return classes.stream().anyMatch(file -> opened.contains(boxed(FileSupport.readBytes(file))));
  }

  private static Map<String, ByteBuffer> classesOf(Path directory) {
    Map<String, ByteBuffer> result = new HashMap<>();
    if (!Files.isDirectory(directory)) {
      return result;
    }
    try (Stream<Path> walk = Files.walk(directory)) {
      walk.filter(file -> file.getFileName().toString().endsWith(".class"))
          .filter(Files::isRegularFile)
          .forEach(file ->
              result.put(
                  directory.relativize(file).toString().replace('\\', '/'),
                  boxed(FileSupport.readBytes(file))));
    } catch (IOException e) {
      throw new UncheckedIOException("GlassBox: cannot read " + directory, e);
    }
    return result;
  }

  private static ByteBuffer boxed(byte[] bytes) {
    return ByteBuffer.wrap(bytes);
  }
}
