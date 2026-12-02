/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.ByteArrayOutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.openide.filesystems.FileUtil;

/**
 * Compiles sources into a plain classes directory, to give {@code HintTest} a real library
 * (compiled only, no source available).
 */
final class LibraryJar {

  private LibraryJar() {}

  /**
   * Compiles the given sources and returns the classes directory's {@link URL}, ready for {@code
   * HintTest#classpath}. Call {@code HintTest.create()} once (its own filesystem bootstrap) before
   * this, or {@code FileUtil.toFileObject} returns {@code null} and the plain {@code file:} URL it
   * falls back to does not resolve later.
   *
   * @param workDir a directory to work in
   * @param sources relative file name to source text
   * @return the classes directory's URL
   */
  static URL compile(Path workDir, Map<String, String> sources) throws Exception {
    Path sourceDir = Files.createDirectories(workDir.resolve("libsrc"));
    Path classesDir = Files.createDirectories(workDir.resolve("libclasses"));
    List<String> args = new ArrayList<>(List.of("-d", classesDir.toString()));
    for (var entry : sources.entrySet()) {
      Path file = sourceDir.resolve(entry.getKey());
      Files.createDirectories(file.getParent());
      Files.writeString(file, entry.getValue(), StandardCharsets.UTF_8);
      args.add(file.toString());
    }
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    int result = compiler.run(null, null, new ByteArrayOutputStream(), args.toArray(new String[0]));
    if (result != 0) {
      throw new IllegalStateException("could not compile the library sources");
    }
    FileUtil.refreshFor(classesDir.toFile());
    var fileObject = FileUtil.toFileObject(FileUtil.normalizeFile(classesDir.toFile()));
    return fileObject != null ? fileObject.toURL() : classesDir.toUri().toURL();
  }
}
