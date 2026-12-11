/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import com.macstab.glassbox.rules.SourceFingerprint;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;

/**
 * Snapshots the main source roots and the policy before {@code compile} reads them, so {@link
 * TransformMojo} can write that snapshot, not one taken after compilation, into the marker.
 * {@code process-sources} is the latest default phase before {@code compile}: a plugin that adds a
 * compile source root in {@code generate-sources} (for example {@code build-helper-maven-plugin})
 * has already run, so the snapshot sees every root the compiler will.
 */
@Mojo(name = "fingerprint", defaultPhase = LifecyclePhase.PROCESS_SOURCES, threadSafe = true)
public class FingerprintMojo extends AbstractGlassBoxMojo {

  /** Creates the mojo; Maven instantiates it. */
  public FingerprintMojo() {}

  @Override
  public void execute() throws MojoExecutionException {
    if (skip) {
      getLog().info("GlassBox is skipped");
      return;
    }
    Path basedir = project.getBasedir().toPath();
    List<Path> sourceRoots =
        project.getCompileSourceRoots().stream().map(Path::of).toList();
    byte[] policy = SourceFingerprint.policyBytes(policyFile().toPath());
    SourceFingerprint.Fingerprint fingerprint = SourceFingerprint.of(basedir, sourceRoots, policy);
    Path snapshot = workDirectory.toPath().resolve("source-fingerprint");
    try {
      Files.createDirectories(snapshot.getParent());
      // No location to record here: TransformMojo owns the marker's location line, this file only
      // round-trips the fingerprint through the same format=4 text.
      Files.writeString(
          snapshot, SourceFingerprint.write("", fingerprint), StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new MojoExecutionException("Cannot write the GlassBox fingerprint " + snapshot, e);
    }
  }
}
