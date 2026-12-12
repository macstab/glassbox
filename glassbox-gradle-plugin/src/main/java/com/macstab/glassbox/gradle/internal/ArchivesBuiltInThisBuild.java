/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

import com.macstab.glassbox.gradle.GlassBoxVerifyNoLeakTask;

/**
 * The archives whose task is part of the current build: executed, {@code UP-TO-DATE} or {@code
 * FROM-CACHE}, as opposed to a file an earlier build left on disk. Filled while the build runs by
 * every archive task (see {@link VerificationWiring}), a plain in-memory set per build, so nothing
 * of it reaches the configuration cache; {@link GlassBoxVerifyNoLeakTask} reads it to decide how
 * far to check each archive it finds.
 */
public abstract class ArchivesBuiltInThisBuild
    implements BuildService<BuildServiceParameters.None> {

  private final Set<Path> built = ConcurrentHashMap.newKeySet();

  /** Creates the service; Gradle instantiates it. */
  public ArchivesBuiltInThisBuild() {}

  /**
   * Records an archive as part of this build.
   *
   * @param archive the archive file
   */
  public void record(File archive) {
    built.add(normalize(archive.toPath()));
  }

  /**
   * Tells whether an archive is part of this build.
   *
   * @param archive the archive file
   * @return {@code true} if its task was recorded
   */
  public boolean isBuilt(Path archive) {
    return built.contains(normalize(archive));
  }

  private static Path normalize(Path path) {
    return path.toAbsolutePath().normalize();
  }
}
