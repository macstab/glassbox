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
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import com.macstab.glassbox.javac.DeclarationScanner;
import com.macstab.glassbox.rules.Declaration;

/**
 * Collects the {@code @GlassBoxFor} declarations of a test suite before it is compiled.
 *
 * <p>Always scans all sources of the suite: the opened library classes are shared by all test
 * classes, so they must hold the declarations of every test class, also when only one file changed.
 */
@CacheableTask
public abstract class GlassBoxScanTask extends DefaultTask {

  /** Creates the task; Gradle instantiates it. */
  public GlassBoxScanTask() {}

  /**
   * The Java sources of the suite.
   *
   * @return the sources
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getSources();

  /**
   * The source directories, to name the files in messages relative to them.
   *
   * @return the source directories
   */
  @Internal
  public abstract ConfigurableFileCollection getSourceRoots();

  /**
   * The compile classpath of the suite, to resolve type names.
   *
   * @return the classpath
   */
  @Classpath
  public abstract ConfigurableFileCollection getClasspath();

  /**
   * The declarations found.
   *
   * @return the declarations file
   */
  @OutputFile
  public abstract RegularFileProperty getDeclarationsFile();

  /** Scans the sources. */
  @TaskAction
  public void scan() {
    List<Path> sources =
        getSources().getFiles().stream()
            .filter(file -> file.getName().endsWith(".java"))
            .map(File::toPath)
            .toList();
    List<Declaration> declarations =
        DeclarationScanner.scan(paths(getSourceRoots()), sources, paths(getClasspath()));
    Path output = getDeclarationsFile().get().getAsFile().toPath();
    try {
      Files.createDirectories(output.getParent());
      Files.writeString(output, Declaration.toJson(declarations), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    getLogger().info("GlassBox: {} @GlassBoxFor declaration(s) found", declarations.size());
  }

  private static List<Path> paths(ConfigurableFileCollection files) {
    return files.getFiles().stream().map(File::toPath).toList();
  }
}
