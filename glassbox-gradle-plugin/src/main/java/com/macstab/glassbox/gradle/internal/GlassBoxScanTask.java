/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.CacheableTask;
import org.gradle.api.tasks.Classpath;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;

import com.macstab.glassbox.javac.DeclarationScanner;
import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.LibraryFingerprint;
import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * Collects the {@code @GlassBoxFor} declarations of a test suite before it is compiled.
 *
 * <p>Always scans all sources of the suite: the opened library classes are shared by all test
 * classes, so they must hold the declarations of every test class, also when only one file changed.
 *
 * <p>Also snapshots the Java files of the source roots, the one input the library copies are made
 * from that {@code OpenedCopies} can check later. The snapshot is taken before the sources are read
 * for the scan, so a save that lands in between shows up as stale, never as fresh; {@link
 * GlassBoxLibrariesTask} turns it into the record next to the copies.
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
   * Every Java file below the source directories, whatever the suite's include and exclude filters:
   * exactly the tree the snapshot walks, and the IDE checks the copies against. Declared as an
   * input too, or editing a file the suite excludes would leave this task {@code UP-TO-DATE} (or
   * {@code FROM-CACHE}) with a snapshot that no longer matches the files.
   *
   * @return the walked tree
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getSnapshotSources();

  /**
   * The Groovy files of the suite's Groovy source directories. They are not scanned, only checked
   * for a {@code @GlassBoxFor} the scan would ignore, so the warning follows their content.
   *
   * @return the Groovy sources
   */
  @InputFiles
  @IgnoreEmptyDirectories
  @PathSensitive(PathSensitivity.RELATIVE)
  public abstract ConfigurableFileCollection getGroovySources();

  /**
   * The source directories as paths relative to the project directory, as the snapshot names them:
   * relative sensitivity of {@link #getSnapshotSources()} does not see where a file's root lies.
   *
   * @return the relative root paths
   */
  @Input
  public abstract ListProperty<String> getSourceRootPaths();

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

  /**
   * The snapshot of the test sources {@link GlassBoxLibrariesTask} reads back. Holds only relative
   * paths and content hashes, so the cache entry stays relocatable.
   *
   * @return the snapshot file
   */
  @OutputFile
  public abstract RegularFileProperty getSnapshotFile();

  /**
   * The build directory, relative to the project directory (absolute when it lies outside): a
   * source root below it is generated and left out of the snapshot, as {@code OpenedCopies} leaves
   * it out when it checks it.
   *
   * @return the build directory path
   */
  @Input
  public abstract Property<String> getBuildDirectoryPath();

  /**
   * The project directory, to make the roots relative in the snapshot. Not an input: only the
   * relative paths it produces are.
   *
   * @return the project directory
   */
  @Internal
  public abstract DirectoryProperty getProjectDirectory();

  /**
   * The encoding the suite's sources are compiled with ({@code options.encoding}); UTF-8 if none is
   * set. The scan reads the sources the way the compiler does.
   *
   * @return the encoding name
   */
  @Input
  @Optional
  public abstract Property<String> getEncoding();

  /**
   * The Java feature version the suite's sources are compiled for ({@code release}, else source
   * compatibility, else the toolchain); the newest the running JDK parses if none is known. It
   * decides what is a valid name in old code, such as {@code var} or {@code record}.
   *
   * @return the feature version
   */
  @Input
  @Optional
  public abstract Property<Integer> getSourceLevel();

  /** Snapshots, then scans the sources. */
  @TaskAction
  public void scan() {
    snapshot();
    warnAboutGroovyDeclarations();
    List<Path> sources =
        getSources().getFiles().stream()
            .filter(file -> file.getName().endsWith(".java"))
            .map(File::toPath)
            .toList();
    List<Declaration> declarations =
        DeclarationScanner.scan(
            FileSupport.paths(getSourceRoots()),
            sources,
            FileSupport.paths(getClasspath()),
            getEncoding().map(Charset::forName).getOrElse(StandardCharsets.UTF_8),
            getSourceLevel().getOrNull());
    FileSupport.write(
        getDeclarationsFile().get().getAsFile().toPath(), Declaration.toJson(declarations));
    getLogger().info("GlassBox: {} @GlassBoxFor declaration(s) found", declarations.size());
  }

  private void warnAboutGroovyDeclarations() {
    Path projectDir = getProjectDirectory().get().getAsFile().toPath();
    List<String> ignored =
        GroovyDeclarations.mentioning(
                getGroovySources().getFiles(),
                getEncoding().map(Charset::forName).getOrElse(StandardCharsets.UTF_8))
            .stream()
            .map(file -> FileSupport.relative(projectDir.toFile(), file))
            .toList();
    if (!ignored.isEmpty()) {
      getLogger()
          .warn(
              "GlassBox: @GlassBoxFor is read from Java sources only, so the declaration in {} is"
                  + " ignored and the library is not opened. Move it into a Java test class.",
              String.join(", ", ignored));
    }
  }

  private void snapshot() {
    Path projectDir = getProjectDirectory().get().getAsFile().toPath();
    Path buildDir = projectDir.resolve(getBuildDirectoryPath().get());
    SourceFingerprint.Fingerprint fingerprint =
        LibraryFingerprint.testSources(projectDir, buildDir, FileSupport.paths(getSourceRoots()));
    FileSupport.write(
        getSnapshotFile().get().getAsFile().toPath(), SourceFingerprint.write("", fingerprint));
  }
}
