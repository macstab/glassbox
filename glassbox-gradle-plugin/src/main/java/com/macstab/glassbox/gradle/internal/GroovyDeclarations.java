/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.util.Collection;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Finds Groovy test sources that mention {@code @GlassBoxFor}. The declarations are read from Java
 * sources only, so one written in Groovy is ignored; this is the cheap text check that lets the
 * scan say so, instead of the test failing later with an {@code IllegalAccessError}.
 */
final class GroovyDeclarations {

  /** The simple or the qualified name, as a whole word. */
  private static final Pattern MENTION = Pattern.compile("\\bGlassBoxFor\\b");

  private GroovyDeclarations() {}

  /** The Groovy files among the given ones whose text mentions the annotation, sorted by path. */
  static List<File> mentioning(Collection<File> files, Charset encoding) {
    return files.stream()
        .filter(file -> file.getName().endsWith(".groovy"))
        .filter(file -> mentions(file, encoding))
        .sorted()
        .toList();
  }

  private static boolean mentions(File file, Charset encoding) {
    try {
      return MENTION.matcher(Files.readString(file.toPath(), encoding)).find();
    } catch (IOException e) {
      // Unreadable or not in this encoding: the Groovy compiler reports it; this is only a hint.
      return false;
    }
  }
}
