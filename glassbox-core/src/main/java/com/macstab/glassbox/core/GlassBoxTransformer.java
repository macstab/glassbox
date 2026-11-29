/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;

import com.macstab.glassbox.core.internal.ClassFiles;
import com.macstab.glassbox.core.internal.ClassIndex;
import com.macstab.glassbox.core.internal.ClassInfo;
import com.macstab.glassbox.core.internal.ClassRewriter;
import com.macstab.glassbox.core.internal.ClassScanner;
import com.macstab.glassbox.core.internal.DispatchAnalyzer;
import com.macstab.glassbox.core.internal.FrameworkAnalyzer;
import com.macstab.glassbox.core.internal.Plan;
import com.macstab.glassbox.core.internal.Planner;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.RuleId;

/**
 * Copies compiled classes into an output directory and opens every {@code @GlassBox} element in the
 * copy.
 *
 * <p>The transformation is a pure function of its inputs: the same input directories and options
 * give byte-identical output. Class files without changes are copied byte for byte; changed class
 * files differ from the original only in access flags. Resources are copied as they are.
 *
 * <pre>{@code
 * Report report = GlassBoxTransformer.transform(classesDir, outputDir, Options.defaults());
 * if (report.hasErrors()) {
 *     report.diagnostics().forEach(d -> System.err.println(d.format()));
 * }
 * }</pre>
 */
public final class GlassBoxTransformer {

  private GlassBoxTransformer() {}

  /**
   * Transforms one directory.
   *
   * @param inputDir the compiled main classes
   * @param outputDir the directory to write; it is emptied first and must not overlap the input
   * @param options the options
   * @return the report; without output if it has errors
   * @throws UncheckedIOException if reading or writing fails
   * @throws IllegalArgumentException if the directories overlap or a file is not a valid class
   */
  public static Report transform(Path inputDir, Path outputDir, Options options) {
    return transform(List.of(inputDir), outputDir, options);
  }

  /**
   * Transforms several directories, for example the outputs of the Java and Kotlin compilers, into
   * one output directory.
   *
   * @param inputDirs the compiled main classes; missing directories are skipped
   * @param outputDir the directory to write; it is emptied first and must not overlap any input
   * @param options the options
   * @return the report; without output if it has errors
   * @throws UncheckedIOException if reading or writing fails
   * @throws IllegalArgumentException if the directories overlap, two inputs contain the same file
   *     or a file is not a valid class
   */
  public static Report transform(List<Path> inputDirs, Path outputDir, Options options) {
    long start = System.nanoTime();
    Path output = outputDir.toAbsolutePath().normalize();
    for (Path input : inputDirs) {
      Path normalized = input.toAbsolutePath().normalize();
      if (output.startsWith(normalized) || normalized.startsWith(output)) {
        throw new IllegalArgumentException(
            "Output directory " + output + " must not overlap the input directory " + normalized);
      }
    }
    Map<String, Path> files = collect(inputDirs);
    Diagnostics diagnostics = new Diagnostics(options.policy());
    Map<String, byte[]> classBytes = new TreeMap<>();
    Map<String, ClassInfo> infos = new TreeMap<>();
    Map<String, String> pathByClass = new TreeMap<>();
    for (Map.Entry<String, Path> file : files.entrySet()) {
      if (!isAnalyzedClass(file.getKey())) {
        continue;
      }
      byte[] bytes = read(file.getValue());
      Optional<String> unsupported = checkVersion(bytes, file.getKey());
      if (unsupported.isPresent()) {
        diagnostics.report(RuleId.GB0303, file.getKey(), unsupported.get());
        continue;
      }
      ClassInfo info = ClassScanner.scan(bytes, true);
      classBytes.put(file.getKey(), bytes);
      infos.put(info.name(), info);
      pathByClass.put(info.name(), file.getKey());
    }
    ClassIndex index = new ClassIndex(infos, options.classpath());
    Plan plan = new Planner(index, diagnostics).plan();
    new DispatchAnalyzer(index, plan, diagnostics).analyze();
    new FrameworkAnalyzer(index, plan, diagnostics).analyze();

    clean(output);
    if (diagnostics.hasErrors()) {
      return new Report(
          List.of(),
          diagnostics.all(),
          new Report.Stats(infos.size(), 0, 0),
          System.nanoTime() - start);
    }
    Map<String, String> classByPath = new TreeMap<>();
    pathByClass.forEach((name, path) -> classByPath.put(path, name));
    int rewritten = 0;
    int copied = 0;
    for (Map.Entry<String, Path> file : files.entrySet()) {
      Path target = output.resolve(file.getKey());
      String className = classByPath.get(file.getKey());
      ClassInfo info = className == null ? null : infos.get(className);
      if (info != null && plan.touches(info)) {
        write(target, ClassRewriter.rewrite(classBytes.get(file.getKey()), plan));
        rewritten++;
      } else {
        copy(file.getValue(), target);
        copied++;
      }
    }
    return new Report(
        plan.widenings(),
        diagnostics.all(),
        new Report.Stats(infos.size(), rewritten, copied),
        System.nanoTime() - start);
  }

  private static Optional<String> checkVersion(byte[] bytes, String path) {
    try {
      return ClassFiles.unsupportedVersion(bytes);
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException(path + ": " + e.getMessage(), e);
    }
  }

  private static boolean isAnalyzedClass(String relativePath) {
    if (!relativePath.endsWith(".class") || relativePath.startsWith("META-INF/")) {
      return false;
    }
    String fileName = relativePath.substring(relativePath.lastIndexOf('/') + 1);
    return !fileName.equals("module-info.class") && !fileName.equals("package-info.class");
  }

  private static Map<String, Path> collect(List<Path> inputDirs) {
    Map<String, Path> files = new TreeMap<>();
    for (Path dir : inputDirs) {
      if (!Files.isDirectory(dir)) {
        continue;
      }
      try (Stream<Path> stream = Files.walk(dir)) {
        for (Path file : stream.filter(Files::isRegularFile).sorted().toList()) {
          String relative = dir.relativize(file).toString().replace('\\', '/');
          Path previous = files.putIfAbsent(relative, file);
          if (previous != null) {
            throw new IllegalArgumentException(
                relative + " exists in two input directories: " + previous + " and " + file);
          }
        }
      } catch (IOException e) {
        throw new UncheckedIOException("Cannot list " + dir, e);
      }
    }
    return files;
  }

  private static void clean(Path output) {
    try {
      Files.createDirectories(output);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot create " + output, e);
    }
    try (Stream<Path> stream = Files.walk(output)) {
      for (Path path : stream.sorted(Comparator.reverseOrder()).toList()) {
        if (!path.equals(output)) {
          Files.delete(path);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot clean " + output, e);
    }
  }

  private static byte[] read(Path file) {
    try {
      return Files.readAllBytes(file);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file, e);
    }
  }

  private static void write(Path target, byte[] bytes) {
    try {
      Files.createDirectories(target.getParent());
      Files.write(target, bytes);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot write " + target, e);
    }
  }

  private static void copy(Path source, Path target) {
    try {
      Files.createDirectories(target.getParent());
      Files.copy(source, target);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot copy " + source + " to " + target, e);
    }
  }
}
