/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import com.macstab.glassbox.core.internal.ClassFiles;
import com.macstab.glassbox.core.internal.ClassIndex;
import com.macstab.glassbox.core.internal.ClassInfo;
import com.macstab.glassbox.core.internal.ClassRewriter;
import com.macstab.glassbox.core.internal.ClassScanner;
import com.macstab.glassbox.core.internal.DispatchAnalyzer;
import com.macstab.glassbox.core.internal.ForPlanner;
import com.macstab.glassbox.core.internal.FrameworkAnalyzer;
import com.macstab.glassbox.core.internal.ModuleExports;
import com.macstab.glassbox.core.internal.Plan;
import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.Diagnostics;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.GlassBoxForSpec;
import com.macstab.glassbox.rules.Names;
import com.macstab.glassbox.rules.OpenedElement;
import com.macstab.glassbox.rules.OpenedElements;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.SourceLocation;
import com.macstab.glassbox.rules.TestCodeMessages;

/**
 * Opens the classes that test code declares with {@code @GlassBoxFor}: classes of dependencies and
 * of other projects of the build.
 *
 * <p>Every classpath entry that contains a declared type is copied as a whole to {@code
 * <output>/entries/<position>/<file name>}: a jar to a jar, a class directory to a directory. In
 * the copy, only the access flags of the opened elements change (and an opened class gains the
 * invisible marker annotation); every other class and resource is copied byte for byte. Jar
 * signatures are removed from the copy ({@link RuleId#GB0304}), because a changed class no longer
 * matches them. The tests then use the copy instead of the original entry.
 *
 * <p>For the leak verification, the opened class files and their originals are written to {@code
 * <output>/opened/} and {@code <output>/original/}.
 *
 * <p>The opened classes have no source: findings point at the {@code @GlassBoxFor} declaration in
 * the test sources ({@link Options#sourceRoots()}) instead.
 */
public final class LibraryTransformer {

  /** The directory of the opened library classes in the output. */
  static final String OPENED_DIRECTORY = "opened";

  /** The directory of the original library classes in the output. */
  static final String ORIGINAL_DIRECTORY = "original";

  private static final Pattern SIGNATURE =
      Pattern.compile("META-INF/[^/]+\\.(SF|RSA|DSA|EC)|META-INF/SIG-[^/]+");

  private static final Pattern VERSIONED_CLASS = Pattern.compile("META-INF/versions/\\d+/(.+)");

  /** Entry time of the written jars, independent of the time zone, so copies are reproducible. */
  private static final LocalDateTime ENTRY_TIME = LocalDateTime.of(1980, 2, 1, 0, 0);

  private LibraryTransformer() {}

  /**
   * Opens the declared types.
   *
   * @param declarations the {@code @GlassBoxFor} declarations of the test sources
   * @param classpath the test classpath without the project's own classes, in classpath order
   * @param projectClasses the project's own compiled classes; they are analyzed for dispatch
   *     conflicts, but never opened here
   * @param outputDir the directory to write; it is emptied first
   * @param options the policy and the test source directories; the classpath of the options is not
   *     used
   * @return the report; without output if it has errors
   */
  public static LibraryReport transform(
      List<Declaration> declarations,
      List<Path> classpath,
      List<Path> projectClasses,
      Path outputDir,
      Options options) {
    long start = System.nanoTime();
    Diagnostics diagnostics =
        new Diagnostics(options.policy(), locator(declarations, options.sourceRoots()));
    Map<String, String> unreadable = new LinkedHashMap<>();
    ClasspathEntries entries = new ClasspathEntries(classpath, unreadable);
    Map<Integer, List<ForPlanner.Request>> byEntry = new TreeMap<>();
    for (Declaration declaration : declarations) {
      SourceLocation location = location(declaration, options.sourceRoots());
      Diagnostics atDeclaration = diagnostics.at(location);
      GlassBoxForSpec spec =
          GlassBoxForSpec.parse(declaration.attributes(), display(declaration), atDeclaration);
      // Every entry with the type is opened: compile and runtime classpath may hold different
      // copies of the same library, for example a class directory and a jar of another project.
      for (int entry : locate(declaration, entries, projectClasses, atDeclaration)) {
        byEntry
            .computeIfAbsent(entry, k -> new ArrayList<>())
            .add(new ForPlanner.Request(declaration, spec, location));
      }
    }
    Map<String, ClassInfo> project = scanDirectories(projectClasses);
    List<Prepared> prepared = new ArrayList<>();
    // Shared across every index of this transformation, so a classpath jar is listed and an
    // external class resolved at most once, even though each library entry gets its own index.
    Map<String, Optional<ClassInfo>> externalClasses = new HashMap<>();
    Map<Path, Set<String>> jarEntryNames = new HashMap<>();
    for (Map.Entry<Integer, List<ForPlanner.Request>> group : byEntry.entrySet()) {
      Path entry = classpath.get(group.getKey());
      Map<String, byte[]> files = entries.read(entry);
      Map<String, ClassInfo> library = new TreeMap<>();
      Set<String> targets = targetResources(group.getValue());
      for (Map.Entry<String, byte[]> file : files.entrySet()) {
        if (!isAnalyzedClass(file.getKey()) && !ClassFiles.isVersionedClass(file.getKey())) {
          continue;
        }
        String location = entry.getFileName() + "!/" + file.getKey();
        try {
          Optional<String> unsupported = ClassFiles.unsupportedVersion(file.getValue());
          if (unsupported.isPresent()) {
            reportSkipped(diagnostics, targets, file.getKey(), location, unsupported.get());
            continue;
          }
          if (isAnalyzedClass(file.getKey())) {
            ClassInfo info = ClassScanner.scan(file.getValue(), true);
            library.put(info.name(), info);
          }
        } catch (RuntimeException e) {
          reportSkipped(
              diagnostics,
              targets,
              file.getKey(),
              location,
              "the class file is malformed (" + e.getMessage() + ")");
        }
      }
      Map<String, ClassInfo> analyzed = new TreeMap<>(project);
      analyzed.putAll(library);
      List<Path> others = new ArrayList<>(classpath);
      others.remove(entry);
      ClassIndex index = new ClassIndex(analyzed, others, externalClasses, jarEntryNames);
      Plan plan = new ForPlanner(index, library.keySet(), diagnostics).plan(group.getValue());
      new DispatchAnalyzer(index, plan, diagnostics).analyze();
      new FrameworkAnalyzer(index, plan, diagnostics).analyze();
      unreadable.putAll(index.unreadable());
      if (!plan.isEmpty() && isSigned(files)) {
        // Reported before the hasErrors gate below: a policy that raises GB0304 to error must stop
        // the write, not just warn after the copy was already produced.
        diagnostics.report(
            RuleId.GB0304,
            entry.getFileName().toString(),
            "the signature was removed from the test copy; code that verifies the signature of"
                + " this jar at runtime fails in tests");
      }
      prepared.add(new Prepared(group.getKey(), entry, files, library, plan));
    }

    ClassIndex.reportUnreadable(unreadable, diagnostics);

    if (diagnostics.hasErrors()) {
      OutputFiles.clean(outputDir, Set.of());
      return new LibraryReport(
          List.of(), List.of(), diagnostics.all(), OpenedElements.EMPTY, System.nanoTime() - start);
    }
    List<LibraryReport.Replacement> replacements = new ArrayList<>();
    List<OpenedElement> opened = new ArrayList<>();
    List<Widening> widenings = new ArrayList<>();
    List<Output> outputs = new ArrayList<>();
    for (Prepared entry : prepared) {
      if (entry.plan().isEmpty()) {
        continue;
      }
      Path copy = outputsOf(entry, outputDir, outputs);
      replacements.add(new LibraryReport.Replacement(entry.path(), copy));
      opened.addAll(entry.plan().opened());
      widenings.addAll(entry.plan().widenings());
    }
    // What the libraries still hold stays where it is until it changes, with the modification time
    // of its input: the compiler of the tests then finds them up to date (see OutputFiles).
    Path root = outputDir.toAbsolutePath().normalize();
    OutputFiles.clean(
        outputDir,
        outputs.stream()
            .map(output -> OutputFiles.relative(root, output.path().toAbsolutePath().normalize()))
            .collect(Collectors.toSet()));
    outputs.forEach(output -> OutputFiles.write(output.path(), output.content(), output.source()));
    return new LibraryReport(
        replacements,
        widenings,
        diagnostics.all(),
        OpenedElements.of(opened),
        System.nanoTime() - start);
  }

  /** The class files of the types the requests open, as the entry names them. */
  private static Set<String> targetResources(List<ForPlanner.Request> requests) {
    Set<String> resources = new HashSet<>();
    for (ForPlanner.Request request : requests) {
      resources.add(request.declaration().type().replace('.', '/') + ".class");
    }
    return resources;
  }

  /**
   * A class file that cannot be processed, too new or malformed, is skipped with a warning, as the
   * rest of the library does not depend on it; the class a declaration opens, also as a {@code
   * META-INF/versions/<N>/} copy, stays an error, because the test cannot get what it asked for.
   */
  private static void reportSkipped(
      Diagnostics diagnostics, Set<String> targets, String path, String location, String problem) {
    Matcher versioned = VERSIONED_CLASS.matcher(path);
    if (targets.contains(versioned.matches() ? versioned.group(1) : path)) {
      diagnostics.report(RuleId.GB0303, location, problem);
    } else {
      diagnostics.reportAtMost(
          RuleId.GB0303,
          Severity.WARN,
          location,
          problem + "; the class is skipped and the test copy keeps it unchanged");
    }
  }

  private record Prepared(
      int position,
      Path path,
      Map<String, byte[]> files,
      Map<String, ClassInfo> library,
      Plan plan) {}

  /**
   * Locates an element of an opened class at the first declaration of its type or of an enclosing
   * type, for the findings of the analyses after planning; the elements of the project's own
   * classes and of superclasses opened with {@code inherited} are not located.
   */
  private static Function<ElementInfo, Optional<SourceLocation>> locator(
      List<Declaration> declarations, List<Path> sourceRoots) {
    Map<String, SourceLocation> byType = new HashMap<>();
    for (Declaration declaration : declarations) {
      byType.computeIfAbsent(declaration.type(), type -> location(declaration, sourceRoots));
    }
    return element -> {
      for (String type = element.ownerName(); ; type = type.substring(0, type.lastIndexOf('$'))) {
        SourceLocation location = byType.get(type);
        if (location != null || type.lastIndexOf('$') < 0) {
          return Optional.ofNullable(location);
        }
      }
    };
  }

  /**
   * The file and line of a declaration: below the first source directory that has the file, else
   * relative to its source directory, as the scan found it.
   */
  private static SourceLocation location(Declaration declaration, List<Path> sourceRoots) {
    for (Path root : sourceRoots) {
      Path file = root.resolve(declaration.source()).toAbsolutePath().normalize();
      if (Files.isRegularFile(file)) {
        return new SourceLocation(file.toString(), declaration.line());
      }
    }
    return new SourceLocation(declaration.source(), declaration.line());
  }

  private static List<Integer> locate(
      Declaration declaration,
      ClasspathEntries entries,
      List<Path> projectClasses,
      Diagnostics diagnostics) {
    String resource = declaration.type().replace('.', '/') + ".class";
    String type = Names.sourceName(declaration.type());
    String element = Names.sourceName(declaration.testClass());
    for (Path dir : projectClasses) {
      if (Files.isRegularFile(dir.resolve(resource))) {
        diagnostics.report(
            RuleId.GB0204, element, TestCodeMessages.belongsToProject(type) + where(declaration));
        return List.of();
      }
    }
    List<Integer> found = entries.findAll(resource);
    if (found.isEmpty()) {
      boolean jdk = ClassLoader.getPlatformClassLoader().getResource(resource) != null;
      diagnostics.report(
          RuleId.GB0204,
          element,
          (jdk ? TestCodeMessages.jdkClass(type) : TestCodeMessages.notOnClasspath(type))
              + where(declaration));
    }
    return found;
  }

  /**
   * Tells whether the copy of an entry would lose its jar signature, so the caller can report
   * {@link RuleId#GB0304} before deciding whether to write any output.
   *
   * @param files the entry's files
   * @return {@code true} if a signature file or a manifest digest would be removed
   */
  private static boolean isSigned(Map<String, byte[]> files) {
    for (String path : files.keySet()) {
      if (SIGNATURE.matcher(path).matches()) {
        return true;
      }
    }
    byte[] manifest = files.get("META-INF/MANIFEST.MF");
    return manifest != null && stripDigests(manifest) != manifest;
  }

  /** A file to write: where, what and the input file it comes from. */
  private record Output(Path path, OutputFiles.Content content, Path source) {}

  /**
   * Collects the files of the copy of an entry, and the opened and original class files for the
   * leak verification.
   *
   * @return the path of the copy
   */
  private static Path outputsOf(Prepared entry, Path outputDir, List<Output> outputs) {
    // The copy keeps the file name: on the module path, the name of an automatic module comes from
    // it.
    Path target =
        outputDir
            .resolve("entries")
            .resolve(String.format("%03d", entry.position()))
            .resolve(entry.path().getFileName());
    boolean jar = Files.isRegularFile(entry.path());
    Map<String, byte[]> output = new LinkedHashMap<>();
    for (Map.Entry<String, byte[]> file : entry.files().entrySet()) {
      String path = file.getKey();
      byte[] bytes = file.getValue();
      if (SIGNATURE.matcher(path).matches()) {
        continue;
      }
      if (path.equals("META-INF/MANIFEST.MF")) {
        bytes = stripDigests(bytes);
      } else if (ModuleExports.isDescriptor(path)) {
        // A named library module exports the opened packages to the tests as well.
        bytes = ModuleExports.export(bytes, entry.plan().packages());
      } else if (path.endsWith(".class") && touches(entry, path)) {
        // Also for a multi-release copy under META-INF/versions/<N>/: the leak verification needs
        // its original and opened bytes too, under the same path as in the jar.
        byte[] rewritten = ClassRewriter.rewrite(bytes, entry.plan());
        // A jar has one modification time; a class directory one per file.
        Path source = jar ? entry.path() : entry.path().resolve(path);
        byte[] original = bytes;
        outputs.add(
            new Output(
                inside(outputDir.resolve(OPENED_DIRECTORY), path),
                out -> out.write(rewritten),
                source));
        outputs.add(
            new Output(
                inside(outputDir.resolve(ORIGINAL_DIRECTORY), path),
                out -> out.write(original),
                source));
        bytes = rewritten;
      }
      output.put(path, bytes);
    }
    if (jar) {
      outputs.add(new Output(target, out -> writeJar(out, output), entry.path()));
    } else {
      output.forEach((path, bytes) -> {
        if (!path.endsWith("/")) {
          outputs.add(
              new Output(
                  inside(target, path), out -> out.write(bytes), entry.path().resolve(path)));
        }
      });
    }
    return target;
  }

  /** A class file is rewritten if the plan touches it; versioned copies follow their base class. */
  private static boolean touches(Prepared entry, String path) {
    var versioned = VERSIONED_CLASS.matcher(path);
    String classPath = versioned.matches() ? versioned.group(1) : path;
    ClassInfo info = entry.library().get(classPath.substring(0, classPath.length() - 6));
    return info != null && entry.plan().touches(info);
  }

  private static byte[] stripDigests(byte[] bytes) {
    try {
      Manifest manifest = new Manifest(new ByteArrayInputStream(bytes));
      boolean changed = false;
      for (Attributes attributes : manifest.getEntries().values()) {
        changed |= attributes.keySet().removeIf(key -> key.toString().endsWith("-Digest"));
      }
      changed |= manifest.getEntries().values().removeIf(Attributes::isEmpty);
      if (!changed) {
        return bytes;
      }
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      manifest.write(out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read a jar manifest", e);
    }
  }

  private static void writeJar(OutputStream out, Map<String, byte[]> files) throws IOException {
    ZipOutputStream zip = new ZipOutputStream(out);
    for (Map.Entry<String, byte[]> entry : files.entrySet()) {
      ZipEntry zipEntry = new ZipEntry(entry.getKey());
      zipEntry.setTimeLocal(ENTRY_TIME);
      zip.putNextEntry(zipEntry);
      zip.write(entry.getValue());
      zip.closeEntry();
    }
    zip.finish();
  }

  private static Map<String, ClassInfo> scanDirectories(List<Path> dirs) {
    Map<String, ClassInfo> result = new TreeMap<>();
    for (Path dir : dirs) {
      if (!Files.isDirectory(dir)) {
        continue;
      }
      try (Stream<Path> stream = Files.walk(dir)) {
        for (Path file : stream.filter(Files::isRegularFile).sorted().toList()) {
          String relative = dir.relativize(file).toString().replace('\\', '/');
          byte[] bytes = Files.readAllBytes(file);
          if (isAnalyzedClass(relative) && ClassFiles.unsupportedVersion(bytes).isEmpty()) {
            ClassInfo info = ClassScanner.scan(bytes, true);
            result.putIfAbsent(info.name(), info);
          }
        }
      } catch (IOException e) {
        throw new UncheckedIOException("Cannot read " + dir, e);
      }
    }
    return result;
  }

  private static boolean isAnalyzedClass(String relativePath) {
    if (!relativePath.endsWith(".class") || relativePath.startsWith("META-INF/")) {
      return false;
    }
    String fileName = relativePath.substring(relativePath.lastIndexOf('/') + 1);
    return !fileName.equals("module-info.class") && !fileName.equals("package-info.class");
  }

  private static String display(Declaration declaration) {
    return "@GlassBoxFor(" + Names.sourceName(declaration.type()) + ")" + where(declaration);
  }

  private static String where(Declaration declaration) {
    return " (in "
        + Names.sourceName(declaration.testClass())
        + ", "
        + declaration.location()
        + ")";
  }

  /**
   * {@code directory.resolve(name)} for the name of an entry of a library, refusing a name that
   * leaves the directory ({@code ../}, an absolute path): a jar is third-party input, and its entry
   * names must never write outside the build's own directory.
   */
  static Path inside(Path directory, String name) {
    Path root = directory.toAbsolutePath().normalize();
    Path target = root.resolve(name).normalize();
    if (!target.startsWith(root)) {
      throw new IllegalStateException("A library entry leaves its directory: " + name);
    }
    return target;
  }

  /** Finds the classpath entries with a class; jar listings are read once. */
  private static final class ClasspathEntries {
    private final List<Path> classpath;
    private final Map<Path, Set<String>> jarEntries = new HashMap<>();
    private final Map<String, String> unreadable;

    ClasspathEntries(List<Path> classpath, Map<String, String> unreadable) {
      this.classpath = classpath;
      this.unreadable = unreadable;
    }

    List<Integer> findAll(String resource) {
      List<Integer> found = new ArrayList<>();
      for (int i = 0; i < classpath.size(); i++) {
        Path entry = classpath.get(i);
        if (Files.isDirectory(entry)
            ? Files.isRegularFile(entry.resolve(resource))
            : Files.isRegularFile(entry) && names(entry).contains(resource)) {
          found.add(i);
        }
      }
      return found;
    }

    private Set<String> names(Path jar) {
      return jarEntries.computeIfAbsent(jar, path -> ClassIndex.listEntries(path, unreadable));
    }

    /** Reads all files of an entry in their original order; directories end with {@code /}. */
    Map<String, byte[]> read(Path entry) {
      Map<String, byte[]> files = new LinkedHashMap<>();
      try {
        if (Files.isDirectory(entry)) {
          try (Stream<Path> stream = Files.walk(entry)) {
            for (Path file : stream.filter(Files::isRegularFile).sorted().toList()) {
              files.put(
                  entry.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
            }
          }
        } else {
          try (ZipFile zip = new ZipFile(entry.toFile())) {
            for (ZipEntry zipEntry : zip.stream().toList()) {
              try (InputStream in = zip.getInputStream(zipEntry)) {
                files.put(
                    zipEntry.getName(), zipEntry.isDirectory() ? new byte[0] : in.readAllBytes());
              }
            }
          }
        }
      } catch (IOException e) {
        throw new UncheckedIOException("Cannot read " + entry, e);
      }
      return files;
    }
  }
}
