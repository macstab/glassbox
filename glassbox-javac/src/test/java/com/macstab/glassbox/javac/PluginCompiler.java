/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/** Compiles sources in-process, with or without the GlassBox plugin. */
final class PluginCompiler {

  private PluginCompiler() {}

  static IntStream releases() {
    int feature = Runtime.version().feature();
    IntStream lts = IntStream.of(17, 21, 25).filter(release -> release <= feature);
    return feature > 25 ? IntStream.concat(lts, IntStream.of(feature)) : lts;
  }

  /** A reported diagnostic in a comparable form. */
  record Finding(Diagnostic.Kind kind, String code, long line, String message) {}

  /** Result of a compilation. */
  record Result(boolean success, List<Finding> findings, Path classes) {
    List<Finding> glassBox() {
      return findings.stream().filter(f -> f.message().startsWith("[GB")).toList();
    }
  }

  static Result compile(
      Path dir, int release, Map<String, String> sources, boolean plugin, String... pluginArgs) {
    return compile(dir, release, sources, List.of(), plugin, pluginArgs);
  }

  /** Compiles sources against the test classpath plus {@code extraClasspath}. */
  static Result compile(
      Path dir,
      int release,
      Map<String, String> sources,
      List<Path> extraClasspath,
      boolean plugin,
      String... pluginArgs) {
    return compile(dir, release, sources, extraClasspath, List.of(), plugin, pluginArgs);
  }

  /** Compiles sources like the other overloads, with additional javac options. */
  static Result compile(
      Path dir,
      int release,
      Map<String, String> sources,
      List<Path> extraClasspath,
      List<String> javacOptions,
      boolean plugin,
      String... pluginArgs) {
    try {
      Path src = Files.createDirectories(dir.resolve("src"));
      Path classes = Files.createDirectories(dir.resolve("classes"));
      List<Path> files = new ArrayList<>();
      for (Map.Entry<String, String> source : new TreeMap<>(sources).entrySet()) {
        Path file = src.resolve(source.getKey());
        Files.createDirectories(file.getParent());
        Files.writeString(file, source.getValue());
        files.add(file);
      }
      String processorPath = System.getProperty("java.class.path");
      String classpath =
          Stream.concat(extraClasspath.stream().map(Path::toString), Stream.of(processorPath))
              .collect(Collectors.joining(File.pathSeparator));
      List<String> options =
          new ArrayList<>(
              List.of(
                  "--release",
                  String.valueOf(release),
                  "-d",
                  classes.toString(),
                  "-classpath",
                  classpath,
                  "-Xlint:-options"));
      options.addAll(javacOptions);
      if (plugin) {
        options.add("-processorpath");
        options.add(processorPath);
        options.add(
            "-Xplugin:"
                + String.join(
                    " ", Stream.concat(Stream.of("GlassBox"), Stream.of(pluginArgs)).toList()));
      } else {
        options.add("-proc:none");
      }
      JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
      DiagnosticCollector<JavaFileObject> collector = new DiagnosticCollector<>();
      boolean success;
      try (StandardJavaFileManager fileManager =
          compiler.getStandardFileManager(collector, null, StandardCharsets.UTF_8)) {
        success =
            compiler
                .getTask(
                    null,
                    fileManager,
                    collector,
                    options,
                    null,
                    fileManager.getJavaFileObjectsFromPaths(files))
                .call();
      }
      List<Finding> findings =
          collector.getDiagnostics().stream()
              .map(
                  d -> new Finding(d.getKind(), d.getCode(), d.getLineNumber(), d.getMessage(null)))
              .toList();
      return new Result(success, findings, classes);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static Map<String, byte[]> files(Path dir) {
    Map<String, byte[]> result = new TreeMap<>();
    try (Stream<Path> stream = Files.walk(dir)) {
      for (Path file : stream.filter(Files::isRegularFile).toList()) {
        result.put(dir.relativize(file).toString(), Files.readAllBytes(file));
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return result;
  }
}
