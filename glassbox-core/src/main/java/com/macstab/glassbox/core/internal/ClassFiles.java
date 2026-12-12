/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

import java.util.Optional;
import java.util.regex.Pattern;

/** Facts about class files that are checked before ASM reads them. */
public final class ClassFiles {

  /**
   * The highest class-file major version the bundled ASM reads and writes: 72 (Java 28) for ASM
   * 9.11.1. A test asserts that ASM accepts this version and rejects the next one.
   */
  public static final int MAX_SUPPORTED_MAJOR = 72;

  /** Lowest major version that has nest-based access (Java 11). */
  public static final int NESTMATES_MAJOR = 55;

  private static final Pattern VERSIONED_CLASS_FILE =
      Pattern.compile("META-INF/versions/\\d+/.+\\.class");

  private static final int MAGIC = 0xCAFEBABE;

  private ClassFiles() {}

  /**
   * Tells whether a path is a class file of a multi-release archive, {@code
   * META-INF/versions/<N>/...}. Such a file is rewritten with the plan of its base class, so its
   * version needs the same check as any analyzed class.
   *
   * @param path the path relative to the archive or directory root, with {@code /} separators
   * @return {@code true} for a versioned class file
   */
  public static boolean isVersionedClass(String path) {
    return VERSIONED_CLASS_FILE.matcher(path).matches();
  }

  /**
   * Reads the major version of a class file.
   *
   * @param bytes the class file
   * @return the major version
   * @throws IllegalArgumentException if the bytes are not a class file
   */
  public static int majorVersion(byte[] bytes) {
    if (bytes.length < 8 || readInt(bytes, 0) != MAGIC) {
      throw new IllegalArgumentException("Not a class file (missing 0xCAFEBABE header)");
    }
    return ((bytes[6] & 0xFF) << 8) | (bytes[7] & 0xFF);
  }

  /**
   * Explains why a class file cannot be processed.
   *
   * @param bytes the class file
   * @return the problem, or empty if the version is supported
   */
  public static Optional<String> unsupportedVersion(byte[] bytes) {
    int major = majorVersion(bytes);
    if (major > MAX_SUPPORTED_MAJOR) {
      return Optional.of(
          "class-file major version "
              + major
              + " (Java "
              + (major - 44)
              + ") is newer than the supported maximum "
              + MAX_SUPPORTED_MAJOR
              + " (Java "
              + (MAX_SUPPORTED_MAJOR - 44)
              + "); upgrade GlassBox");
    }
    return Optional.empty();
  }

  private static int readInt(byte[] bytes, int offset) {
    return ((bytes[offset] & 0xFF) << 24)
        | ((bytes[offset + 1] & 0xFF) << 16)
        | ((bytes[offset + 2] & 0xFF) << 8)
        | (bytes[offset + 3] & 0xFF);
  }
}
