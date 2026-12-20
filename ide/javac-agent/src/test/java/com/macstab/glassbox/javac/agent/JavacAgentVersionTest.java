/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.security.cert.Certificate;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.AgentJars;

/** The version the agent publishes: its jar's, or unknown, but the agent always starts. */
class JavacAgentVersionTest {

  @TempDir Path dir;

  @Test
  void theVersionIsTheImplementationVersionOfTheAgentJar() throws IOException {
    assertThat(JavacAgent.version(domain(jar("with", "2.0.0").toUri().toURL()))).isEqualTo("2.0.0");
  }

  @Test
  void aJarWithoutAVersionIsUnknown() throws IOException {
    assertThat(JavacAgent.version(domain(jar("without", null).toUri().toURL())))
        .isEqualTo(AgentJars.UNKNOWN);
  }

  @Test
  void aLocationThatIsNoFileOrNoCodeSourceAtAllIsUnknown() throws IOException {
    // Not a URI (a space), a URI of no file system, and classes without a code source.
    assertThat(JavacAgent.version(domain(new URL("file:/agents/my agent.jar"))))
        .isEqualTo(AgentJars.UNKNOWN);
    assertThat(JavacAgent.version(domain(new URL("http://example.invalid/agent.jar"))))
        .isEqualTo(AgentJars.UNKNOWN);
    assertThat(JavacAgent.version(new ProtectionDomain(null, null))).isEqualTo(AgentJars.UNKNOWN);
  }

  private static ProtectionDomain domain(URL location) {
    return new ProtectionDomain(new CodeSource(location, (Certificate[]) null), null);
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
