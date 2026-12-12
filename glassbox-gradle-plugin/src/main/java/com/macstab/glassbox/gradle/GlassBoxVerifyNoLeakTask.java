/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import com.macstab.glassbox.core.LeakVerifier;
import com.macstab.glassbox.core.TestApiVerifier;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Json;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.RuleId;

/**
 * Proves that no opened class reached a jar, war or other archive the project produces.
 *
 * <p>Runs as part of {@code check} and before every publishing task (the {@code publishing} group,
 * and any task named {@code publish*}); publishing fails if it was excluded or disabled. Every
 * archive task also checks the file it writes, whether or not this task runs. {@code glassbox {
 * failOnLeak = false }} turns the findings into warnings, logged on every build.
 */
@DisableCachingByDefault(
    because =
        "A safety check of the produced archives; cheap, and its result must not come from a cache")
public abstract class GlassBoxVerifyNoLeakTask extends DefaultTask {

  private static final String EXACT_COPY_ONLY = "exactCopyOnly";

  /** Creates the task; Gradle instantiates it. */
  public GlassBoxVerifyNoLeakTask() {}

  /**
   * The compiler output of the main code.
   *
   * @return the class directories
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getOriginalClasses();

  /**
   * The opened classes.
   *
   * @return the directory
   */
  @InputDirectory
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract DirectoryProperty getOpenedClasses();

  /**
   * The output directories of {@code glassboxLibraries<Suite>}: the opened library classes and
   * their originals.
   *
   * @return the directories
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getLibraryClasses();

  /**
   * The runtime classpath of the main code, which must not contain the test API (GB0212).
   *
   * @return the classpath
   */
  @org.gradle.api.tasks.Classpath
  public abstract ConfigurableFileCollection getMainRuntimeClasspath();

  /**
   * The output file of every archive task of the project, whether or not it exists yet; {@link
   * #verify()} checks only the ones that exist on disk when it runs, built in this build or an
   * earlier one. This task builds none of them itself, so it has no dependency on any of them, with
   * one exception: {@link #getMainArtifact()}, the main {@code jar}, is wired as an input and so is
   * built before this task runs.
   *
   * @return the archives
   */
  @InputFiles
  @PathSensitive(PathSensitivity.NAME_ONLY)
  public abstract ConfigurableFileCollection getArtifacts();

  /**
   * The main jar, which must contain the compiler output unchanged.
   *
   * @return the main jar
   */
  @InputFile
  @Optional
  @PathSensitive(PathSensitivity.NAME_ONLY)
  public abstract RegularFileProperty getMainArtifact();

  /**
   * The archives that are part of this build, which {@link #verify()} checks in full; any other
   * archive it finds is only checked for an exact opened class.
   *
   * @return the service
   */
  @Internal
  public abstract Property<ArchivesBuiltInThisBuild> getBuiltArchives();

  /**
   * The policy, for the severity of leaks.
   *
   * @return the policy file
   */
  @InputFile
  @PathSensitive(PathSensitivity.NONE)
  public abstract RegularFileProperty getPolicyFile();

  /**
   * Whether a leak fails the build.
   *
   * @return the flag
   */
  @Input
  public abstract Property<Boolean> getFailOnLeak();

  /**
   * Whether GlassBox's test API and engine may reach the main code; their findings (GB0212) are
   * then warnings.
   *
   * @return the flag
   */
  @Input
  public abstract Property<Boolean> getAllowGlassBoxInMain();

  /**
   * The verification report.
   *
   * @return the report file
   */
  @OutputFile
  public abstract RegularFileProperty getReportFile();

  /** Verifies all artifacts. */
  @TaskAction
  public void verify() {
    try {
      List<Path> originals = new ArrayList<>(paths(getOriginalClasses()));
      List<Path> opened = new ArrayList<>(List.of(getOpenedClasses().get().getAsFile().toPath()));
      for (Path libraries : paths(getLibraryClasses())) {
        originals.add(libraries.resolve("original"));
        opened.add(libraries.resolve("opened"));
      }
      // Not every registered archive task has actually run, in this build or an earlier one;
      // filtering here, when this task executes, rather than in the file collection itself, keeps
      // the check off the archives' existence (a filesystem read, unlike resolving their
      // configured location) out of the configuration cache.
      List<Path> artifacts = paths(getArtifacts()).stream().filter(Files::isRegularFile).toList();
      Path main =
          getMainArtifact().isPresent() ? getMainArtifact().get().getAsFile().toPath() : null;
      Policy policy =
          PolicyJson.read(
              Files.readString(getPolicyFile().get().getAsFile().toPath()),
              warning -> getLogger().warn("{}", warning));
      // An archive a task of this build produced is checked in full. One an earlier build left
      // behind was written from other classes than the current compiler output: a class it holds
      // that has been narrowed since looks exactly like a widened one, so it is only checked for
      // an exact copy of an opened class. The main jar is always part of this build (an input).
      ArchivesBuiltInThisBuild builtArchives = getBuiltArchives().get();
      List<Path> builtThisBuild =
          artifacts.stream()
              .filter(artifact -> artifact.equals(main) || builtArchives.isBuilt(artifact))
              .toList();
      List<Path> leftOver = artifacts.stream().filter(a -> !builtThisBuild.contains(a)).toList();
      getLogger()
          .info(
              "GlassBox: archives built in this build, checked in full: {}", names(builtThisBuild));
      getLogger()
          .info(
              "GlassBox: archives left over from earlier builds, checked for exact opened copies"
                  + " only: {}",
              names(leftOver));
      List<Diagnostic> leaks =
          new ArrayList<>(LeakVerifier.verify(originals, opened, builtThisBuild, main, policy));
      if (!leftOver.isEmpty()) {
        leaks.addAll(LeakVerifier.verifyExactCopies(originals, opened, leftOver, policy));
        leaks.sort(Diagnostic.ORDER);
      }
      // Like the full leak check, only for what this build produced: an old jar left behind may
      // hold anything and must not fail a build that never made it.
      List<Diagnostic> testApi =
          TestApiVerifier.verify(paths(getMainRuntimeClasspath()), builtThisBuild, policy);
      if (getAllowGlassBoxInMain().get()) {
        getLogger()
            .warn(
                "GlassBox: [{}] the check that GlassBox's test API and engine stay out of the main"
                    + " code is disabled (glassbox.allowGlassBoxInMain = true)",
                RuleId.GB0212);
        testApi = TestApiVerifier.asWarnings(testApi);
      }
      if (!testApi.isEmpty()) {
        leaks.addAll(testApi);
      }
      writeReport(artifacts, leftOver, leaks);
      boolean fail = getFailOnLeak().get();
      if (!fail) {
        getLogger()
            .warn(
                "GlassBox: [{}] leak verification is disabled (glassbox.failOnLeak = false)",
                RuleId.GB0602);
      }
      LeakReporting.reportOrFail(getLogger(), fail, leaks);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Whether an archive this task's last run could only check for an exact opened copy, because
   * nothing in that build produced it, is part of this build: its earlier verdict is then not
   * enough, and the task must run again to check it in full.
   *
   * @return {@code true} if the last report names such an archive that is built now, or cannot be
   *     read
   */
  boolean exactCopyOnlyArchiveIsBuiltNow() {
    Path report = getReportFile().get().getAsFile().toPath();
    if (!Files.isRegularFile(report)) {
      return false;
    }
    try {
      Object parsed = Json.parse(Files.readString(report, StandardCharsets.UTF_8));
      ArchivesBuiltInThisBuild builtArchives = getBuiltArchives().get();
      if (parsed instanceof Map<?, ?> root && root.get(EXACT_COPY_ONLY) instanceof List<?> names) {
        return names.stream()
            .anyMatch(name -> builtArchives.isBuilt(Path.of(String.valueOf(name))));
      }
      return false;
    } catch (IOException | RuntimeException e) {
      return true;
    }
  }

  private void writeReport(List<Path> artifacts, List<Path> leftOver, List<Diagnostic> leaks)
      throws IOException {
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("format", 1);
    root.put(
        "artifacts",
        artifacts.stream().map(path -> path.getFileName().toString()).sorted().toList());
    root.put(EXACT_COPY_ONLY, leftOver.stream().map(Path::toString).sorted().toList());
    List<Object> entries = new ArrayList<>();
    for (Diagnostic leak : leaks) {
      Map<String, Object> entry = new LinkedHashMap<>();
      entry.put("rule", leak.rule().name());
      entry.put("severity", leak.severity().name());
      entry.put("entry", leak.element());
      entry.put("message", leak.message());
      entries.add(entry);
    }
    root.put("leaks", entries);
    Path report = getReportFile().get().getAsFile().toPath();
    Files.createDirectories(report.getParent());
    Files.writeString(report, Json.write(root), StandardCharsets.UTF_8);
  }

  private static List<String> names(List<Path> artifacts) {
    return artifacts.stream().map(path -> path.getFileName().toString()).sorted().toList();
  }

  private static List<Path> paths(ConfigurableFileCollection files) {
    return files.getFiles().stream().map(File::toPath).toList();
  }
}
