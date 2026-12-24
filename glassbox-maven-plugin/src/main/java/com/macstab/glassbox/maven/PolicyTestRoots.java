/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.maven.project.MavenProject;

import com.macstab.glassbox.rules.LibraryFingerprint;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.SourceFingerprint;
import com.macstab.glassbox.rules.SourceFingerprint.Fingerprint;
import com.macstab.glassbox.rules.SourceFingerprint.Marker;

/**
 * Brings the {@code testSourceRoots} of {@code policy.json} up to date when test compilation
 * starts, the first moment the project's test source roots are final. {@code glassbox:policy}
 * writes the policy at {@code initialize}, before a plugin such as {@code
 * build-helper-maven-plugin} adds a test root ({@code add-test-source}, bound to {@code
 * generate-test-sources}); Maven compiles and runs that root as test code, and the IDEs, which tell
 * test code from main code by the policy alone, must too.
 *
 * <p>Only {@code testSourceRoots} changes, and only if the roots differ. The records of what the
 * opened classes ({@code opened-classes.location}) and the library copies ({@code
 * libraries/test.fingerprint}) were made from hold a digest of the policy, which {@code
 * glassbox:transform} took before this rewrite; the test roots decide nothing those were made from,
 * so a record that named the policy before the rewrite is made to name it after, instead of
 * reporting the copies as stale on every build. A record that already named another policy stays as
 * it is.
 */
final class PolicyTestRoots {

  private PolicyTestRoots() {}

  /**
   * Rewrites the policy of {@code project} with its current test source roots, if they differ.
   *
   * @param project the project whose test compilation starts
   * @return whether the policy was rewritten
   * @throws IOException if a file cannot be read or written
   */
  static boolean refresh(MavenProject project) throws IOException {
    Path work = Path.of(project.getBuild().getDirectory(), "glassbox");
    Path file = work.resolve("policy.json");
    if (!Files.isRegularFile(file)) {
      return false;
    }
    byte[] before = Files.readAllBytes(file);
    Policy policy = PolicyJson.read(new String(before, StandardCharsets.UTF_8));
    Path basedir = project.getBasedir().toPath();
    List<String> roots =
        project.getTestCompileSourceRoots().stream()
            .map(root -> AbstractGlassBoxMojo.location(basedir, Path.of(root)))
            .toList();
    if (roots.equals(policy.testSourceRoots())) {
      return false;
    }
    byte[] after =
        PolicyJson.write(policy.withTestSourceRoots(roots)).getBytes(StandardCharsets.UTF_8);
    Files.write(file, after);
    // The opened classes' record digests the project version with the policy, the library
    // copies' record the policy alone.
    byte[] version = SourceFingerprint.policyBytes(work.resolve(PolicyFiles.VERSION_FILE));
    String was = digest(basedir, before);
    String now = digest(basedir, after);
    Path marker = work.resolve("opened-classes.location");
    if (Files.isRegularFile(marker)) {
      Marker read = SourceFingerprint.read(Files.readString(marker, StandardCharsets.UTF_8));
      Fingerprint recorded = read.fingerprint();
      if (recorded != null
          && recorded
              .policyDigest()
              .equals(digest(basedir, SourceFingerprint.policyBytes(before, version)))) {
        Files.writeString(
            marker,
            SourceFingerprint.write(
                read.location(),
                withDigest(
                    recorded, digest(basedir, SourceFingerprint.policyBytes(after, version)))),
            StandardCharsets.UTF_8);
      }
    }
    Path libraries = work.resolve("libraries").resolve(LibraryFingerprint.FILE_NAME);
    if (Files.isRegularFile(libraries)) {
      LibraryFingerprint recorded =
          LibraryFingerprint.read(Files.readString(libraries, StandardCharsets.UTF_8));
      if (recorded != null && recorded.sources().policyDigest().equals(was)) {
        Files.writeString(
            libraries,
            new LibraryFingerprint(
                    withDigest(recorded.sources(), now), recorded.artifacts(), recorded.declaring())
                .write(),
            StandardCharsets.UTF_8);
      }
    }
    return true;
  }

  private static Fingerprint withDigest(Fingerprint fingerprint, String digest) {
    return new Fingerprint(fingerprint.roots(), fingerprint.entries(), digest);
  }

  /** The policy digest the fingerprints record, as {@link SourceFingerprint} computes it. */
  private static String digest(Path basedir, byte[] policy) {
    return SourceFingerprint.of(basedir, List.of(), policy).policyDigest();
  }
}
