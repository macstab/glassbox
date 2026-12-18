/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputDirectory;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.work.DisableCachingByDefault;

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

  /** Creates the task; the plugin registers it as {@code verifyGlassBoxNoLeak}. */
  protected GlassBoxVerifyNoLeakTask() {}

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
  @Classpath
  public abstract ConfigurableFileCollection getMainRuntimeClasspath();

  /**
   * The output file of every archive task of the project, whether or not it exists yet; the task
   * checks only the ones that exist on disk when it runs, built in this build or an earlier one.
   * This task builds none of them itself, so it has no dependency on any of them, with one
   * exception: {@link #getMainArtifact()}, the main {@code jar}, is wired as an input and so is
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
}
