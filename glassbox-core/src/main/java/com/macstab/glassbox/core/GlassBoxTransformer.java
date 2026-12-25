/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.core.internal.ClassFiles;
import com.macstab.glassbox.core.internal.ClassIndex;
import com.macstab.glassbox.core.internal.ClassInfo;
import com.macstab.glassbox.core.internal.ClassRewriter;
import com.macstab.glassbox.core.internal.ClassScanner;
import com.macstab.glassbox.core.internal.DispatchAnalyzer;
import com.macstab.glassbox.core.internal.FrameworkAnalyzer;
import com.macstab.glassbox.core.internal.ModuleExports;
import com.macstab.glassbox.core.internal.Plan;
import com.macstab.glassbox.core.internal.Planner;
import com.macstab.glassbox.core.internal.SourceLocator;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.OpenedElements;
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

  private static final Pattern VERSIONED_CLASS = Pattern.compile("META-INF/versions/\\d+/(.+)");

  private GlassBoxTransformer() {}

  /**
   * Transforms one directory.
   *
   * @param inputDir the compiled main classes
   * @param outputDir the directory to write; what it holds beyond the result is removed, a file
   *     whose content stays is left untouched; it must not overlap the input
   * @param options the options
   * @return the report; without output if it has errors
   * @throws UncheckedIOException if reading or writing fails
   * @throws IllegalArgumentException if the directories overlap
   */
  public static Report transform(Path inputDir, Path outputDir, Options options) {
    return transform(List.of(inputDir), outputDir, options);
  }

  /**
   * Transforms several directories, for example the outputs of the Java and Kotlin compilers, into
   * one output directory.
   *
   * @param inputDirs the compiled main classes; missing directories are skipped
   * @param outputDir the directory to write; what it holds beyond the result is removed, a file
   *     whose content stays is left untouched; it must not overlap any input
   * @param options the options
   * @return the report; without output if it has errors
   * @throws UncheckedIOException if reading or writing fails
   * @throws IllegalArgumentException if the directories overlap or two inputs contain the same file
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
    Map<String, byte[]> classBytes = new TreeMap<>();
    Map<String, ClassInfo> infos = new TreeMap<>();
    Map<String, String> pathByClass = new TreeMap<>();
    Map<String, byte[]> bytesByClass = new HashMap<>();
    // Locates only the elements with a finding, once the classes below are read.
    SourceLocator sources = new SourceLocator(options.sourceRoots(), bytesByClass::get);
    Diagnostics diagnostics =
        new Diagnostics(options.policy(), sources::locate, sources::locateDeclaration);
    // Reading and scanning are independent per file and run in parallel; the results are merged in
    // path order, so diagnostics and output stay deterministic.
    List<Scanned> scanned =
        files.entrySet().parallelStream()
            .filter(file ->
                isAnalyzedClass(file.getKey()) || ClassFiles.isVersionedClass(file.getKey()))
            .map(file -> Scanned.of(file.getKey(), read(file.getValue())))
            .sorted(Comparator.comparing(Scanned::path))
            .toList();
    for (Scanned file : scanned) {
      if (file.unsupported() != null) {
        diagnostics.report(RuleId.GB0303, file.path(), file.unsupported());
        continue;
      }
      ClassInfo info = file.info();
      if (info == null) {
        continue; // a versioned copy: only its version is checked here
      }
      classBytes.put(file.path(), file.bytes());
      infos.put(info.name(), info);
      pathByClass.put(info.name(), file.path());
      bytesByClass.put(info.name(), file.bytes());
    }
    ClassIndex index = new ClassIndex(infos, options.classpath());
    Plan plan = new Planner(index, diagnostics).plan();
    new DispatchAnalyzer(index, plan, diagnostics).analyze();
    new FrameworkAnalyzer(index, plan, diagnostics).analyze();
    ClassIndex.reportUnreadable(index.unreadable(), diagnostics);

    if (diagnostics.hasErrors()) {
      clean(output, Set.of());
      return new Report(
          List.of(),
          diagnostics.all(),
          new Report.Stats(infos.size(), 0, 0),
          OpenedElements.EMPTY,
          System.nanoTime() - start);
    }
    // What the input still holds stays where it is until it changes: a build tool that watches the
    // output (the Maven compiler's change detection) then sees only the files that changed.
    clean(output, files.keySet());
    Map<String, String> classByPath = new TreeMap<>();
    pathByClass.forEach((name, path) -> classByPath.put(path, name));
    List<Map.Entry<String, Path>> rewrite = new ArrayList<>();
    List<Map.Entry<String, Path>> copy = new ArrayList<>();
    for (Map.Entry<String, Path> file : files.entrySet()) {
      String className = classByPath.get(file.getKey());
      // A multi-release copy of an opened class is rewritten with the same plan as its base class;
      // the internal class name inside its bytes, not its path, decides what ClassRewriter changes.
      ClassInfo info =
          className != null ? infos.get(className) : versionedBaseInfo(file.getKey(), infos);
      (info != null && plan.touches(info) ? rewrite : copy).add(file);
    }
    rewrite.parallelStream()
        .forEach(file ->
            write(
                output.resolve(file.getKey()),
                ClassRewriter.rewrite(
                    classBytes.containsKey(file.getKey())
                        ? classBytes.get(file.getKey())
                        : read(file.getValue()),
                    plan)));
    // Blackbox test modules read the module like any other: the opened packages are exported.
    SortedSet<String> packages = plan.packages();
    List<Map.Entry<String, Path>> descriptors =
        packages.isEmpty()
            ? List.of()
            : copy.stream().filter(file -> ModuleExports.isDescriptor(file.getKey())).toList();
    copy.removeAll(descriptors);
    for (Map.Entry<String, Path> file : descriptors) {
      write(output.resolve(file.getKey()), ModuleExports.export(read(file.getValue()), packages));
    }
    copy.parallelStream().forEach(file -> copy(file.getValue(), output.resolve(file.getKey())));
    int rewritten = rewrite.size() + descriptors.size();
    int copied = copy.size();
    return new Report(
        plan.widenings(),
        diagnostics.all(),
        new Report.Stats(infos.size(), rewritten, copied),
        OpenedElements.of(plan.opened()),
        System.nanoTime() - start);
  }

  /** One read class file: either scanned or with an unsupported version. */
  private record Scanned(
      String path, byte[] bytes, @Nullable ClassInfo info, @Nullable String unsupported) {
    static Scanned of(String path, byte[] bytes) {
      Optional<String> unsupported;
      try {
        unsupported = ClassFiles.unsupportedVersion(bytes);
      } catch (IllegalArgumentException e) {
        // Fewer bytes than the header, or no class file at all, for example left empty by a crash.
        return malformed(path, bytes, e);
      }
      if (unsupported.isPresent()) {
        return new Scanned(path, bytes, null, unsupported.get());
      }
      if (!isAnalyzedClass(path)) {
        return new Scanned(path, bytes, null, null);
      }
      try {
        return new Scanned(path, bytes, ClassScanner.scan(bytes, true), null);
      } catch (RuntimeException e) {
        // ASM reports a truncated or damaged class file with whatever exception it trips over.
        return malformed(path, bytes, e);
      }
    }

    private static Scanned malformed(String path, byte[] bytes, RuntimeException cause) {
      return new Scanned(
          path, bytes, null, "the class file is malformed (" + cause.getMessage() + ")");
    }
  }

  /** The {@link ClassInfo} of the base class of a {@code META-INF/versions/<N>/} copy, if any. */
  private static @Nullable ClassInfo versionedBaseInfo(
      String relativePath, Map<String, ClassInfo> infos) {
    var versioned = VERSIONED_CLASS.matcher(relativePath);
    if (!versioned.matches() || !versioned.group(1).endsWith(".class")) {
      return null;
    }
    String basePath = versioned.group(1);
    return infos.get(basePath.substring(0, basePath.length() - ".class".length()));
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

  /**
   * Creates {@code output} and removes from it every file whose relative path is not in {@code
   * keep}, then every directory left empty.
   */
  private static void clean(Path output, Set<String> keep) {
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
        } else if (!keep.contains(output.relativize(path).toString().replace('\\', '/'))) {
          Files.delete(path);
        }
      }
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot clean " + output, e);
    }
  }

  private static void deleteIfEmpty(Path directory) throws IOException {
    try (Stream<Path> children = Files.list(directory)) {
      if (children.findAny().isEmpty()) {
        Files.delete(directory);
      }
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
      if (Files.isRegularFile(target) && Arrays.equals(Files.readAllBytes(target), bytes)) {
        return;
      }
      Files.createDirectories(target.getParent());
      Files.write(target, bytes);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot write " + target, e);
    }
  }

  private static void copy(Path source, Path target) {
    try {
      if (Files.isRegularFile(target) && Files.mismatch(source, target) == -1) {
        return;
      }
      Files.createDirectories(target.getParent());
      Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot copy " + source + " to " + target, e);
    }
  }
}
