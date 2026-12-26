/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.AgentJars.Action;

class AgentJarsTest {

  @TempDir Path dir;

  @Test
  void theVersionIsTheImplementationVersionOfTheManifest() throws IOException {
    assertThat(AgentJars.version(jar("with", "2.0.0"))).isEqualTo("2.0.0");
  }

  @Test
  void aJarWithoutAVersionOrAManifestOrNotAJarHasNone() throws IOException {
    assertThat(AgentJars.version(jar("without", null))).isNull();
    Path bare = dir.resolve("bare.jar");
    try (OutputStream out = Files.newOutputStream(bare);
        JarOutputStream jar = new JarOutputStream(out)) {
      jar.flush();
    }
    assertThat(AgentJars.version(bare)).isNull();
    assertThat(AgentJars.version(Files.writeString(dir.resolve("no.jar"), "text"))).isNull();
    assertThat(AgentJars.version(dir.resolve("missing.jar"))).isNull();
  }

  @Test
  void withoutARunningAgentItIsOfferedUnlessDeclined() {
    assertThat(AgentJars.decide(null, "2.0.0", false)).isEqualTo(Action.ADD);
    assertThat(AgentJars.decide(null, "2.0.0", true)).isEqualTo(Action.NONE);
  }

  @Test
  void aRunningAgentOlderThanTheBundledOneOrOfUnknownVersionIsOfferedAnUpdateEvenIfDeclined() {
    assertThat(AgentJars.decide("1.1.0", "2.0.0", false)).isEqualTo(Action.UPDATE);
    assertThat(AgentJars.decide("1.1.0", "2.0.0", true)).isEqualTo(Action.UPDATE);
    // An agent of a release that published "true" is older than any that publishes its version.
    assertThat(AgentJars.decide("true", "2.0.0", false)).isEqualTo(Action.UPDATE);
    assertThat(AgentJars.decide(AgentJars.UNKNOWN, "2.0.0", false)).isEqualTo(Action.UPDATE);
    assertThat(AgentJars.decide("2.0.0-SNAPSHOT", "2.0.0", false)).isEqualTo(Action.UPDATE);
  }

  @Test
  void aRunningAgentOfTheBundledVersionOrOfAnUnknownBundleIsLeftAlone() {
    assertThat(AgentJars.decide("2.0.0", "2.0.0", false)).isEqualTo(Action.NONE);
    assertThat(AgentJars.decide("2.0", "2.0.0", false)).isEqualTo(Action.NONE);
    assertThat(AgentJars.decide("1.1.0", null, false)).isEqualTo(Action.NONE);
    // A bundled version that is no version cannot be compared: nothing to offer.
    assertThat(AgentJars.decide("1.1.0", "dev", false)).isEqualTo(Action.NONE);
  }

  @Test
  void aRunningAgentNewerThanTheBundledOneIsNotOfferedADowngrade() {
    // A hand-configured newer agent must not be replaced by the older bundled one.
    assertThat(AgentJars.decide("2.1.0", "2.0.0", false)).isEqualTo(Action.NONE);
    assertThat(AgentJars.decide("2.1.0", "2.0.0", true)).isEqualTo(Action.NONE);
  }

  private Path jar(String name, String version) throws IOException {
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    if (version != null) {
      manifest.getMainAttributes().put(Attributes.Name.IMPLEMENTATION_VERSION, version);
    }
    Path file = dir.resolve(name + ".jar");
    try (OutputStream out = Files.newOutputStream(file);
        JarOutputStream jar = new JarOutputStream(out, manifest)) {
      jar.flush();
    }
    return file;
  }
}
