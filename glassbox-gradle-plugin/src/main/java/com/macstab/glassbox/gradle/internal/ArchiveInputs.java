/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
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
   * @param openedDirectories the directories holding the opened classes
   * @return {@code true} if something GlassBox wrote may have gone into the archive
   */
  static boolean packsGlassBoxFiles(
      Collection<File> inputs, Path glassbox, Path policy, Collection<Path> openedDirectories) {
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
    return !classes.isEmpty() && copiesAnOpenedClass(classes, openedDirectories);
  }

  private static boolean copiesAnOpenedClass(List<Path> classes, Collection<Path> directories) {
    Set<ByteBuffer> opened = new HashSet<>();
    for (Path directory : directories) {
      if (!Files.isDirectory(directory)) {
        continue;
      }
      try (Stream<Path> walk = Files.walk(directory)) {
        walk.filter(file -> file.getFileName().toString().endsWith(".class"))
            .filter(Files::isRegularFile)
            .forEach(file -> opened.add(boxed(FileSupport.readBytes(file))));
      } catch (IOException e) {
        throw new UncheckedIOException("GlassBox: cannot read " + directory, e);
      }
    }
    return classes.stream().anyMatch(file -> opened.contains(boxed(FileSupport.readBytes(file))));
  }

  private static ByteBuffer boxed(byte[] bytes) {
    return ByteBuffer.wrap(bytes);
  }
}
