/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Keeps an output directory in step with the input it is made from. What the input still holds
 * stays where it is until it changes, and every output file carries the modification time of its
 * input file: a build tool that watches the output (the Maven compiler's change detection, which
 * looks for newer class files and jars) then sees a change exactly when the input changed.
 */
final class OutputFiles {

  private OutputFiles() {}

  /**
   * Creates {@code output} and removes from it every file whose relative path is not in {@code
   * keep} and every symbolic link (a write must not follow one out of the directory), then every
   * directory left empty.
   *
   * @param output the output directory
   * @param keep the relative paths, separated by {@code /}, of the files that stay
   */
  static void clean(Path output, Set<String> keep) {
    try {
      Files.createDirectories(output);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot create " + output, e);
    }
    try (Stream<Path> stream = Files.walk(output)) {
      // Deepest first, so a directory is looked at after what it held.
      for (Path path : stream.sorted(Comparator.reverseOrder()).toList()) {
        if (path.equals(output)) {
          continue;
        }
        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
          deleteIfEmpty(path);
        } else if (Files.isSymbolicLink(path) || !keep.contains(relative(output, path))) {
          Files.delete(path);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot clean " + output, e);
    }
  }

  /**
   * The path of a file below a directory, as {@link #clean} expects it in {@code keep}.
   *
   * @param directory the directory
   * @param file a file below it
   * @return the relative path, separated by {@code /}
   */
  static String relative(Path directory, Path file) {
    return directory.relativize(file).toString().replace('\\', '/');
  }

  private static void deleteIfEmpty(Path directory) throws IOException {
    try (Stream<Path> children = Files.list(directory)) {
      if (children.findAny().isEmpty()) {
        Files.delete(directory);
      }
    }
  }

  /** The content of a file, written to a stream. */
  @FunctionalInterface
  interface Content {
    void writeTo(OutputStream out) throws IOException;
  }

  /**
   * Writes a file unless it already holds this content, and gives it the modification time of its
   * input.
   *
   * @param target the output file
   * @param content the content
   * @param source the input file the content comes from
   */
  static void write(Path target, Content content, Path source) {
    try {
      ByteArrayOutputStream buffer = new ByteArrayOutputStream();
      content.writeTo(buffer);
      byte[] bytes = buffer.toByteArray();
      if (!Files.isRegularFile(target) || !Arrays.equals(Files.readAllBytes(target), bytes)) {
        Files.createDirectories(target.getParent());
        Files.write(target, bytes);
      }
      setModified(target, Files.getLastModifiedTime(source));
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot write " + target, e);
    }
  }

  /**
   * Copies a file unless the target already is the same, and gives it the modification time of the
   * source.
   *
   * @param source the input file
   * @param target the output file
   */
  static void copy(Path source, Path target) {
    try {
      if (!Files.isRegularFile(target) || Files.mismatch(source, target) != -1) {
        Files.createDirectories(target.getParent());
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
      }
      setModified(target, Files.getLastModifiedTime(source));
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot copy " + source + " to " + target, e);
    }
  }

  private static void setModified(Path target, FileTime modified) throws IOException {
    if (!modified.equals(Files.getLastModifiedTime(target))) {
      Files.setLastModifiedTime(target, modified);
    }
  }
}
