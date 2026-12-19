/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.gradle.internal;

import java.io.File;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

import org.gradle.api.services.BuildService;
import org.gradle.api.services.BuildServiceParameters;

/**
 * The archives whose task is part of the current build: executed, {@code UP-TO-DATE} or {@code
 * FROM-CACHE}, as opposed to a file an earlier build left on disk. Filled while the build runs by
 * every archive task (see {@link VerificationWiring}), a plain in-memory set per build, so nothing
 * of it reaches the configuration cache; {@link VerifyNoLeakTask} reads it to decide how far to
 * check each archive it finds.
 */
public abstract class ArchivesBuiltInThisBuild
    implements BuildService<BuildServiceParameters.None> {

  private final Map<Path, BooleanSupplier> built = new ConcurrentHashMap<>();

  /** Creates the service; Gradle instantiates it. */
  public ArchivesBuiltInThisBuild() {}

  /**
   * Records an archive as part of this build, with the question whether something GlassBox wrote
   * went into it: a pure function of the archive task's inputs, so it holds whether the task ran,
   * is {@code UP-TO-DATE} or came {@code FROM-CACHE}. Asked only when an archive cannot be read and
   * only after the task has finished, so the inputs are not inspected for archives that need no
   * answer.
   *
   * @param archive the archive file
   * @param packsGlassBoxFiles whether something GlassBox wrote may have gone into the archive
   */
  public void record(File archive, BooleanSupplier packsGlassBoxFiles) {
    built.put(normalize(archive.toPath()), packsGlassBoxFiles);
  }

  /**
   * Tells whether an archive is part of this build.
   *
   * @param archive the archive file
   * @return {@code true} if its task was recorded
   */
  public boolean isBuilt(Path archive) {
    return built.containsKey(normalize(archive));
  }

  /**
   * Tells whether an archive of this build holds nothing GlassBox wrote, so that its "not checked"
   * finding is noise.
   *
   * @param archive the archive file
   * @return {@code true} if its task was recorded and nothing GlassBox wrote went into it
   */
  public boolean hasNothingToMiss(Path archive) {
    BooleanSupplier packsGlassBoxFiles = built.get(normalize(archive));
    return packsGlassBoxFiles != null && !packsGlassBoxFiles.getAsBoolean();
  }

  private static Path normalize(Path path) {
    return path.toAbsolutePath().normalize();
  }
}
