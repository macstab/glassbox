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
import java.util.stream.Collectors;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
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
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * Proves that no opened class reached a jar, war or other archive the project produces.
 *
 * <p>Runs as part of {@code check} and before every {@code publish*} task. It can only be disabled
 * with {@code glassbox { failOnLeak = false }}, which logs a warning on every build.
 */
@DisableCachingByDefault(
    because =
        "A safety check of the produced archives; cheap, and its result must not come from a cache")
public abstract class GlassBoxVerifyNoLeakTask extends DefaultTask {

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
   * All archives the project produces.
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
      List<Path> artifacts = paths(getArtifacts());
      Path main =
          getMainArtifact().isPresent() ? getMainArtifact().get().getAsFile().toPath() : null;
      List<Diagnostic> leaks =
          LeakVerifier.verify(
              originals,
              opened,
              artifacts,
              main,
              PolicyJson.read(Files.readString(getPolicyFile().get().getAsFile().toPath())));
      List<Diagnostic> testApi =
          TestApiVerifier.verify(
              paths(getMainRuntimeClasspath()),
              artifacts,
              PolicyJson.read(Files.readString(getPolicyFile().get().getAsFile().toPath())));
      if (getAllowGlassBoxInMain().get()) {
        getLogger()
            .warn(
                "GlassBox: [{}] the check that GlassBox's test API and engine stay out of the main"
                    + " code is disabled (glassbox.allowGlassBoxInMain = true)",
                RuleId.GB0212);
        testApi = TestApiVerifier.asWarnings(testApi);
      }
      if (!testApi.isEmpty()) {
        leaks = new ArrayList<>(leaks);
        leaks.addAll(testApi);
      }
      writeReport(artifacts, leaks);
      boolean fail = getFailOnLeak().get();
      if (!fail) {
        getLogger()
            .warn(
                "GlassBox: [{}] leak verification is disabled (glassbox.failOnLeak = false)",
                RuleId.GB0602);
      }
      // GB0603 (an artifact not checked) is not a leak: it gets its own header, so a result that
      // holds only GB0603 never reads as "opened classes leaked" when none did.
      List<Diagnostic> findings = leaks.stream().filter(d -> d.rule() != RuleId.GB0603).toList();
      List<Diagnostic> notChecked = leaks.stream().filter(d -> d.rule() == RuleId.GB0603).toList();
      List<String> messages = new ArrayList<>();
      if (!findings.isEmpty()) {
        messages.add(
            "GlassBox: opened classes leaked into produced artifacts:\n  "
                + findings.stream().map(Diagnostic::format).collect(Collectors.joining("\n  ")));
      }
      if (!notChecked.isEmpty()) {
        messages.add(
            "GlassBox: artifacts not checked:\n  "
                + notChecked.stream().map(Diagnostic::format).collect(Collectors.joining("\n  ")));
      }
      if (!messages.isEmpty()) {
        // Both messages are built before either is logged or thrown, so a leak that fails the
        // build never hides a not-checked artifact reported in the same run, or the other way
        // around.
        String message = String.join("\n", messages);
        if (fail && leaks.stream().anyMatch(d -> d.severity() == Severity.ERROR)) {
          throw new GradleException(message);
        }
        getLogger().warn(message);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private void writeReport(List<Path> artifacts, List<Diagnostic> leaks) throws IOException {
    Map<String, Object> root = new LinkedHashMap<>();
    root.put("format", 1);
    root.put(
        "artifacts",
        artifacts.stream().map(path -> path.getFileName().toString()).sorted().toList());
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

  private static List<Path> paths(ConfigurableFileCollection files) {
    return files.getFiles().stream().map(File::toPath).toList();
  }
}
