/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * Snapshots the main source roots and the policy before compilation reads them, so {@link
 * GlassBoxClassesTask} can write that snapshot, not one taken after compilation, into the marker.
 * {@code compileJava} runs after this task (see {@code MainTransformation}); a save that lands
 * between the snapshot and the marker being written still shows up as stale, never as fresh.
 */
@CacheableTask
public abstract class GlassBoxFingerprintTask extends DefaultTask {

  /** Creates the task; Gradle instantiates it. */
  public GlassBoxFingerprintTask() {}

  /**
   * The main source directories, the same ones {@link GlassBoxClassesTask#getSourceRoots()} uses.
   *
   * @return the source directories
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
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
   * The snapshot {@link GlassBoxClassesTask} reads back.
   *
   * @return the snapshot file
   */
  @OutputFile
  public abstract RegularFileProperty getSnapshotFile();

  /**
   * The build directory, relative to the project directory (absolute when it lies outside): a
   * source root below it is generated and left out of the fingerprint, as {@code OpenedCopies}
   * leaves it out when it reads the marker. An input because it decides which roots are recorded;
   * relative, so the cache entry stays relocatable.
   *
   * @return the build directory path
   */
  @Input
  public abstract Property<String> getBuildDirectoryPath();

  /**
   * The project directory, to make {@link #getSourceRoots()} and {@link #getPolicyFile()} relative
   * in the fingerprint. Not an input: only the relative paths it produces are, so the cache entry
   * stays relocatable.
   *
   * @return the project directory
   */
  @Internal
  public abstract DirectoryProperty getProjectDirectory();

  /** Computes the fingerprint and writes the snapshot. */
  @TaskAction
  public void snapshot() {
    List<Path> sourceRoots = getSourceRoots().getFiles().stream().map(File::toPath).toList();
    Path projectDir = getProjectDirectory().get().getAsFile().toPath();
    Path buildDir = projectDir.resolve(getBuildDirectoryPath().get());
    try {
      byte[] policy = Files.readAllBytes(getPolicyFile().get().getAsFile().toPath());
      SourceFingerprint.Fingerprint fingerprint =
          SourceFingerprint.of(projectDir, buildDir, sourceRoots, policy);
      Path snapshot = getSnapshotFile().get().getAsFile().toPath();
      Files.createDirectories(snapshot.getParent());
      // No location to record here: GlassBoxClassesTask owns the marker's location line, this
      // file only round-trips the fingerprint through the same format=4 text.
      Files.writeString(snapshot, SourceFingerprint.write("", fingerprint), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
