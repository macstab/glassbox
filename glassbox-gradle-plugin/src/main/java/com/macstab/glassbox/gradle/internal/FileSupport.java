/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.gradle.api.file.FileCollection;

/**
 * The file and path handling the tasks share: one way to turn a collection into paths, one way to
 * name a path relative to a base directory, and reads and writes whose failure names the file.
 */
public final class FileSupport {

  private FileSupport() {}

  /** The files of a collection as paths, in the order of the collection. */
  public static List<Path> paths(FileCollection files) {
    return files.getFiles().stream().map(File::toPath).toList();
  }

  /**
   * A path relative to a base directory, with {@code /} as the separator on every platform; the
   * absolute path (also with {@code /}) where there is no relative one, for example another drive
   * on Windows. What the policy, the snapshots and the location marker record, so a build cache
   * entry stays relocatable.
   */
  public static String relative(File base, File target) {
    try {
      return base.toPath().relativize(target.toPath()).toString().replace('\\', '/');
    } catch (IllegalArgumentException e) {
      return target.getAbsolutePath().replace('\\', '/');
    }
  }

  /** The content of a file as UTF-8 text. */
  public static String read(Path file) {
    try {
      return Files.readString(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("GlassBox: cannot read " + file, e);
    }
  }

  /** The content of a file as bytes. */
  public static byte[] readBytes(Path file) {
    try {
      return Files.readAllBytes(file);
    } catch (IOException e) {
      throw new UncheckedIOException("GlassBox: cannot read " + file, e);
    }
  }

  /** The lines of a file as UTF-8 text. */
  public static List<String> readLines(Path file) {
    try {
      return Files.readAllLines(file, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("GlassBox: cannot read " + file, e);
    }
  }

  /** Writes UTF-8 text, creating the parent directories. */
  public static void write(Path file, String content) {
    try {
      Files.createDirectories(file.getParent());
      Files.writeString(file, content, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException("GlassBox: cannot write " + file, e);
    }
  }
}
