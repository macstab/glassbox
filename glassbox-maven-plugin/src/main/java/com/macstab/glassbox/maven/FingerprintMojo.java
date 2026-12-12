/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.nio.file.Path;
import java.util.List;

import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;

import com.macstab.glassbox.rules.SourceFingerprint;

/**
 * Snapshots the main source roots and the policy before {@code compile} reads them, so {@link
 * TransformMojo} can use that snapshot, not one taken after compilation, for the marker. Hands the
 * fingerprint to {@code transform} through the project's context value ({@link
 * GlassBoxExtension#FINGERPRINT}): both goals run in the same Maven process, so nothing needs to
 * survive on disk between them, and nothing is left behind for a later build without this goal to
 * misread as still current.
 *
 * <p>{@code process-sources} is the latest default phase before {@code compile}, so a plugin that
 * adds a compile source root in {@code generate-sources} (for example {@code
 * build-helper-maven-plugin}'s default binding) has already run by the time this goal executes. A
 * root added later — bound after this goal within {@code process-sources} itself, or to {@code
 * compile} or a later phase — is missing from the snapshot; {@link TransformMojo} notices and
 * fingerprints every root itself, at the old, after-compile limit.
 */
@Mojo(name = "fingerprint", defaultPhase = LifecyclePhase.PROCESS_SOURCES, threadSafe = true)
public class FingerprintMojo extends AbstractGlassBoxMojo {

  /** Creates the mojo; Maven instantiates it. */
  public FingerprintMojo() {}

  @Override
  public void execute() {
    if (skip) {
      getLog().info("GlassBox: skipped (glassbox.skip)");
      return;
    }
    Path basedir = project.getBasedir().toPath();
    List<Path> sourceRoots = project.getCompileSourceRoots().stream().map(Path::of).toList();
    byte[] policy = SourceFingerprint.policyBytes(policyFile().toPath());
    SourceFingerprint.Fingerprint fingerprint =
        SourceFingerprint.of(
            basedir, Path.of(project.getBuild().getDirectory()), sourceRoots, policy);
    project.setContextValue(GlassBoxExtension.FINGERPRINT, fingerprint);
  }
}
