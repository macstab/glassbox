/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import com.macstab.glassbox.core.LibraryReport;
import com.macstab.glassbox.core.LibraryTransformer;
import com.macstab.glassbox.core.Options;
import com.macstab.glassbox.core.Widening;
import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.LibraryFingerprint;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * Opens the classes that a test suite declares with {@code @GlassBoxFor}, in copies of the
 * classpath entries that contain them.
 *
 * <p>The replaced entries are listed in {@link #getReplacementsFile()}, one {@code original copy}
 * pair of absolute paths per line, separated by a tab; the suite's compile and test tasks use the
 * copies instead of the originals. The task is fast and its outputs name absolute paths, so it is
 * not cached; up-to-date checks apply.
 *
 * <p>Next to the list it writes {@link #getFingerprintFile()}, what the copies were made from: the
 * test sources as {@link GlassBoxScanTask} snapshotted them, the originals and the policy. The IDE
 * support checks it before it swaps a copy in.
 */
@DisableCachingByDefault(because = "fast, and the list of replaced entries holds absolute paths")
public abstract class GlassBoxLibrariesTask extends DefaultTask {

  /** Creates the task; Gradle instantiates it. */
  public GlassBoxLibrariesTask() {}

  /**
   * The declarations written by {@link GlassBoxScanTask}.
   *
   * @return the declarations file
   */
  @InputFile
  @PathSensitive(PathSensitivity.NONE)
  public abstract RegularFileProperty getDeclarationsFile();

  /**
   * The test sources snapshot of {@link GlassBoxScanTask}, taken before it read the sources.
   *
   * @return the snapshot file
   */
  @InputFile
  @PathSensitive(PathSensitivity.NONE)
  public abstract RegularFileProperty getSourcesSnapshotFile();

  /**
   * The project directory, to make the originals relative in the record. Not an input.
   *
   * @return the project directory
   */
  @Internal
  public abstract DirectoryProperty getProjectDirectory();

  /**
   * The classpath of the suite without the project's own classes, in classpath order.
   *
   * @return the classpath
   */
  @Classpath
  public abstract ConfigurableFileCollection getClasspath();

  /**
   * The absolute paths of the classpath entries. {@link #getClasspath()} compares content only, but
   * {@link #getReplacementsFile()} names the originals by path and the suite's classpath matches
   * its entries against them: a library that moves (another archive name, version or Gradle user
   * home) with the same content must run the task again, or its copy would no longer replace it.
   * Not cacheable, so the absolute paths cost nothing.
   *
   * @return the entry paths, in classpath order
   */
  @Input
  public List<String> getClasspathEntries() {
    List<String> result = new ArrayList<>();
    for (File file : getClasspath()) {
      result.add(file.getAbsolutePath());
    }
    return result;
  }

  /**
   * The project's compiled main classes, analyzed for dispatch conflicts.
   *
   * @return the class directories
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getProjectClasses();

  /**
   * The source directories of the suite, to name the file of a {@code @GlassBoxFor} declaration in
   * findings; its line is part of the declarations file.
   *
   * @return the source directories
   */
  @Internal
  public abstract ConfigurableFileCollection getSourceRoots();

  /**
   * The policy written by {@link GlassBoxPolicyTask}.
   *
   * @return the policy file
   */
  @InputFile
  @PathSensitive(PathSensitivity.NONE)
  public abstract RegularFileProperty getPolicyFile();

  /**
   * The directory with the opened copies and, for the leak verification, the opened classes and
   * their originals.
   *
   * @return the output directory
   */
  @OutputDirectory
  public abstract DirectoryProperty getOutputDirectory();

  /**
   * The replaced classpath entries.
   *
   * @return the replacements file
   */
  @OutputFile
  public abstract RegularFileProperty getReplacementsFile();

  /**
   * What the copies were made from, checked by the IDE support before it uses them.
   *
   * @return the fingerprint file
   */
  @OutputFile
  public abstract RegularFileProperty getFingerprintFile();

  /**
   * The opened elements, read by the javac plugin while the suite compiles.
   *
   * @return the access file
   */
  @OutputFile
  public abstract RegularFileProperty getAccessFile();

  /**
   * The JSON report.
   *
   * @return the report file
   */
  @OutputFile
  public abstract RegularFileProperty getReportFile();

  /** Opens the declared classes and fails on errors. */
  @TaskAction
  public void transform() {
    List<Declaration> declarations =
        Declaration.fromJson(FileSupport.read(getDeclarationsFile().get().getAsFile().toPath()));
    Options options =
        Options.defaults()
            .withPolicy(
                PolicyJson.read(
                    FileSupport.read(getPolicyFile().get().getAsFile().toPath()),
                    warning -> getLogger().warn("{}", warning)))
            .withSourceRoots(FileSupport.paths(getSourceRoots()));
    LibraryReport result =
        LibraryTransformer.transform(
            declarations,
            FileSupport.paths(getClasspath()),
            FileSupport.paths(getProjectClasses()),
            getOutputDirectory().get().getAsFile().toPath(),
            options);
    Path report = write(getReportFile(), result.toJson());
    write(getAccessFile(), result.opened().toJson());
    for (Diagnostic warning : result.diagnostics(Severity.WARN)) {
      getLogger().warn("GlassBox: {}", warning.format());
    }
    for (Widening widening : result.widenings()) {
      getLogger()
          .info(
              "GlassBox: opened {} ({} -> {}) for {}",
              widening.element(),
              widening.from().keyword(),
              widening.to().keyword(),
              widening.origin());
    }
    if (result.hasErrors()) {
      throw new GradleException(
          "GlassBox: found "
              + result.diagnostics(Severity.ERROR).size()
              + " error(s) in @GlassBoxFor declarations:\n  "
              + result.diagnostics(Severity.ERROR).stream()
                  .map(Diagnostic::format)
                  .collect(Collectors.joining("\n  "))
              + "\nReport: "
              + report);
    }
    // Only after the error check: a failed step must not leave a replaced list and a record
    // that the IDE support would take for fresh copies.
    write(
        getReplacementsFile(),
        result.replacements().stream()
            .map(r -> r.original().toAbsolutePath() + "\t" + r.copy().toAbsolutePath() + "\n")
            .collect(Collectors.joining()));
    writeFingerprint(result, declarations);
  }

  private void writeFingerprint(LibraryReport result, List<Declaration> declarations) {
    Path projectDir = getProjectDirectory().get().getAsFile().toPath();
    SourceFingerprint.Fingerprint sources =
        SourceFingerprint.read(
                FileSupport.read(getSourcesSnapshotFile().get().getAsFile().toPath()))
            .fingerprint();
    if (sources == null) {
      throw new IllegalStateException(
          "GlassBox: the test sources snapshot of glassboxScan is unreadable");
    }
    byte[] policy = FileSupport.readBytes(getPolicyFile().get().getAsFile().toPath());
    List<Path> originals =
        result.replacements().stream().map(LibraryReport.Replacement::original).toList();
    write(
        getFingerprintFile(),
        LibraryFingerprint.of(projectDir, sources, policy, originals, declarations).write());
  }

  /**
   * Reads the original-to-copy pairs listed in a replacements file, so a caller can tell which
   * classpath an original came from before adding its copy to one.
   *
   * @param replacements the file written by this task
   * @return the pairs, original to copy, in the order of the list
   */
  static Map<File, File> readPairs(File replacements) {
    Map<File, File> result = new LinkedHashMap<>();
    if (!replacements.isFile()) {
      return result;
    }
    for (String line : FileSupport.readLines(replacements.toPath())) {
      int tab = line.indexOf('\t');
      if (tab > 0) {
        result.put(new File(line.substring(0, tab)), new File(line.substring(tab + 1)));
      }
    }
    return result;
  }

  private static Path write(RegularFileProperty property, String content) {
    Path file = property.get().getAsFile().toPath();
    FileSupport.write(file, content);
    return file;
  }
}
