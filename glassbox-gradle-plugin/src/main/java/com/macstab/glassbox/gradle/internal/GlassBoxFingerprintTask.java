/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.nio.file.Path;
import java.util.List;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * Snapshots the main source roots, the policy and the project version before compilation reads
 * them, so {@link GlassBoxClassesTask} can write that snapshot, not one taken after compilation,
 * into the marker. {@code compileJava} runs after this task (see {@code MainTransformation}); a
 * save that lands between the snapshot and the marker being written still shows up as stale, never
 * as fresh.
 */
@DisableCachingByDefault(because = "Writes a tiny file faster than a cache entry is restored")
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
   * The project version written by {@link GlassBoxPolicyTask}: with {@code closeExpired} it decides
   * what is opened, so the marker digests it with the policy.
   *
   * @return the version file
   */
  @InputFile
  @PathSensitive(PathSensitivity.NONE)
  public abstract RegularFileProperty getVersionFile();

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
    List<Path> sourceRoots = FileSupport.paths(getSourceRoots());
    Path projectDir = getProjectDirectory().get().getAsFile().toPath();
    Path buildDir = projectDir.resolve(getBuildDirectoryPath().get());
    byte[] policy =
        SourceFingerprint.policyBytes(
            getPolicyFile().get().getAsFile().toPath(),
            getVersionFile().get().getAsFile().toPath());
    SourceFingerprint.Fingerprint fingerprint =
        SourceFingerprint.of(projectDir, buildDir, sourceRoots, policy);
    // No location to record here: GlassBoxClassesTask owns the marker's location line, this
    // file only round-trips the fingerprint through the same format=4 text.
    FileSupport.write(
        getSnapshotFile().get().getAsFile().toPath(), SourceFingerprint.write("", fingerprint));
  }
}
