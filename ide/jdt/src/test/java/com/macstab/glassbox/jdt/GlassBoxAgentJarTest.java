/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.Attributes;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.AgentJars;

/** How the agent treats its own jar: the version it publishes and the bootstrap search path. */
class GlassBoxAgentJarTest {

  @TempDir Path dir;

  @Test
  void theVersionIsTheImplementationVersionOfTheJarOrUnknownWithoutOne() throws IOException {
    assertThat(GlassBoxAgent.version(jar("with", "2.0.0"))).isEqualTo("2.0.0");
    assertThat(GlassBoxAgent.version(jar("without", null))).isEqualTo(AgentJars.UNKNOWN);
  }

  @Test
  void aFailedAppendClosesTheJarAndFailsTheStart() throws IOException {
    AtomicReference<JarFile> appended = new AtomicReference<>();
    Instrumentation failing =
        instrumentation(file -> {
          appended.set(file);
          throw new IllegalArgumentException("not appendable");
        });

    assertThatThrownBy(() -> GlassBoxAgent.appendToBootstrap(failing, jar("agent", "2.0.0")))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("not appendable");
    assertThatThrownBy(() -> appended.get().getManifest())
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aSuccessfulAppendKeepsTheJarOpen() throws IOException {
    AtomicReference<JarFile> appended = new AtomicReference<>();

    GlassBoxAgent.appendToBootstrap(instrumentation(appended::set), jar("agent", "2.0.0"));

    try (JarFile file = appended.get()) {
      assertThat(file.getManifest().getMainAttributes().getValue("Implementation-Version"))
          .isEqualTo("2.0.0");
    }
  }

  /** An instrumentation whose {@code appendToBootstrapClassLoaderSearch} runs the given action. */
  private static Instrumentation instrumentation(java.util.function.Consumer<JarFile> append) {
    return (Instrumentation)
        Proxy.newProxyInstance(
            Instrumentation.class.getClassLoader(),
            new Class<?>[] {Instrumentation.class},
            (proxy, method, arguments) -> {
              if (method.getName().equals("appendToBootstrapClassLoaderSearch")) {
                append.accept((JarFile) arguments[0]);
                return null;
              }
              throw new UnsupportedOperationException(method.getName());
            });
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
