/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.jar.JarFile;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.rules.AgentJars;

/**
 * The GlassBox agent for the Eclipse compiler (Eclipse IDE, the Eclipse JDT language server of VS
 * Code, and the batch compiler ECJ).
 *
 * <p>Add it to the JVM that runs the compiler:
 *
 * <ul>
 *   <li>Eclipse: {@code -javaagent:/path/to/glassbox-jdt.jar} in {@code eclipse.ini}, after {@code
 *       -vmargs},
 *   <li>VS Code: {@code "java.jdt.ls.vmargs": "... -javaagent:/path/to/glassbox-jdt.jar"}.
 * </ul>
 *
 * <p>It extends the visibility checks of the compiler ({@code canBeSeenBy}) with the GlassBox rules
 * for test code; see {@link JdtAccess}. The hook classes are added to the bootstrap class path, so
 * the OSGi bundles of Eclipse can reach them.
 */
public final class GlassBoxAgent {

  private GlassBoxAgent() {}

  /**
   * Entry point for {@code -javaagent}.
   *
   * @param arguments ignored
   * @param instrumentation the instrumentation of the JVM
   */
  public static void premain(@Nullable String arguments, Instrumentation instrumentation) {
    install(instrumentation);
  }

  /**
   * Entry point for attaching to a running JVM.
   *
   * @param arguments ignored
   * @param instrumentation the instrumentation of the JVM
   */
  public static void agentmain(@Nullable String arguments, Instrumentation instrumentation) {
    install(instrumentation);
  }

  private static void install(Instrumentation instrumentation) {
    // A second copy of the agent (another jar name, another setting that adds it) would weave every
    // class again, which breaks the first weaving; the first copy serves the whole JVM.
    if (System.getProperty(JdtHook.KEY) != null) {
      return;
    }
    String version = AgentJars.UNKNOWN;
    try {
      Path jar =
          Path.of(GlassBoxAgent.class.getProtectionDomain().getCodeSource().getLocation().toURI());
      appendToBootstrap(instrumentation, jar);
      version = version(jar);
    } catch (IOException e) {
      throw new UncheckedIOException("GlassBox: cannot read the agent jar", e);
    } catch (URISyntaxException e) {
      throw new IllegalStateException("GlassBox: cannot locate the agent jar", e);
    }
    try {
      // The transformer, the weaver and ASM come from the bootstrap loader, like the hook: classes
      // of one package must share a loader.
      Class.forName("com.macstab.glassbox.jdt.JdtHook", true, null)
          .getMethod("publish", String.class)
          .invoke(null, version);
      Class<?> type = Class.forName("com.macstab.glassbox.jdt.WeavingTransformer", true, null);
      instrumentation.addTransformer(
          (ClassFileTransformer) type.getDeclaredConstructor().newInstance());
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("GlassBox: cannot start the agent", e);
    }
  }

  /** The version of the agent jar, or {@link AgentJars#UNKNOWN} if its manifest names none. */
  static String version(Path jar) {
    String published = AgentJars.version(jar);
    return published == null ? AgentJars.UNKNOWN : published;
  }

  /**
   * Adds the agent jar to the bootstrap search path. The JVM reads classes from the open jar for
   * the rest of its life, so on success the jar must stay open; only a failed append closes it.
   */
  static void appendToBootstrap(Instrumentation instrumentation, Path jar) throws IOException {
    JarFile file = new JarFile(jar.toFile());
    try {
      instrumentation.appendToBootstrapClassLoaderSearch(file);
    } catch (RuntimeException e) {
      file.close();
      throw e;
    }
  }
}
