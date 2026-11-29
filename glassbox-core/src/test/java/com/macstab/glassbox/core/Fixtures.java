/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/** Compiles Java fixtures in-process and runs them. */
final class Fixtures {

  private Fixtures() {}

  /**
   * Returns the {@code --release} values the running JDK can compile and run: 17, 21 and 25 where
   * available, plus the running JDK's own release when it is newer (latest GA or early access).
   */
  static IntStream releases() {
    int feature = Runtime.version().feature();
    IntStream lts = IntStream.of(17, 21, 25).filter(release -> release <= feature);
    return feature > 25 ? IntStream.concat(lts, IntStream.of(feature)) : lts;
  }

  /** Compiles sources, failing the test with javac's output on errors. */
  static Path compile(Path dir, int release, Map<String, String> sources, Path... classpath) {
    Result result = tryCompile(dir, release, sources, classpath);
    if (!result.success()) {
      throw new AssertionError("Fixture did not compile:\n" + result.output());
    }
    return result.classes();
  }

  /** Compiles sources and returns javac's result. */
  static Result tryCompile(Path dir, int release, Map<String, String> sources, Path... classpath) {
    try {
      Path src = Files.createDirectories(dir.resolve("src"));
      Path classes = Files.createDirectories(dir.resolve("classes"));
      List<String> files = new ArrayList<>();
      for (Map.Entry<String, String> source : new TreeMap<>(sources).entrySet()) {
        Path file = src.resolve(source.getKey());
        Files.createDirectories(file.getParent());
        Files.writeString(file, source.getValue());
        files.add(file.toString());
      }
      List<String> path = new ArrayList<>();
      for (Path entry : classpath) {
        path.add(entry.toString());
      }
      path.add(System.getProperty("java.class.path"));
      List<String> options =
          List.of(
              "--release",
              String.valueOf(release),
              "-d",
              classes.toString(),
              "-proc:none",
              "-Xlint:-options",
              "-classpath",
              String.join(File.pathSeparator, path));
      JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
      StringWriter output = new StringWriter();
      boolean success;
      try (StandardJavaFileManager fileManager =
          compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
        success =
            compiler
                .getTask(
                    output,
                    fileManager,
                    null,
                    options,
                    null,
                    fileManager.getJavaFileObjectsFromStrings(files))
                .call();
      }
      return new Result(success, output.toString(), classes);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Calls a static no-argument method of a class loaded from the given directories. */
  static Object call(String className, String method, Path... classpath) {
    try {
      URL[] urls = new URL[classpath.length];
      for (int i = 0; i < classpath.length; i++) {
        urls[i] = classpath[i].toUri().toURL();
      }
      try (URLClassLoader loader = new URLClassLoader(urls, Fixtures.class.getClassLoader())) {
        Method target = loader.loadClass(className).getMethod(method);
        return target.invoke(null);
      }
    } catch (ReflectiveOperationException e) {
      throw new AssertionError("Cannot call " + className + "." + method, e);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Reads all files below a directory, keyed by relative path. */
  static Map<String, byte[]> files(Path dir) {
    Map<String, byte[]> result = new TreeMap<>();
    try (Stream<Path> stream = Files.walk(dir)) {
      for (Path file : stream.filter(Files::isRegularFile).toList()) {
        result.put(dir.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return result;
  }

  /** Result of a compilation. */
  record Result(boolean success, String output, Path classes) {}
}
