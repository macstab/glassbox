/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.lang.instrument.Instrumentation;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

/**
 * The GlassBox agent for javac in the editor: NetBeans (nb-javac) and every tool that runs javac in
 * process for editing.
 *
 * <p>Add it to the JVM that runs the compiler, for NetBeans in {@code etc/netbeans.conf}: {@code
 * -J-javaagent:/path/to/glassbox-javac-agent.jar} in {@code netbeans_default_options}.
 *
 * <p>It extends the visibility checks of javac ({@code Resolve.isAccessible}) with the GlassBox
 * rules for test code; see {@link JavacAccess}. Builds do not need it: the javac plugin of the
 * GlassBox Gradle and Maven plugins compiles tests against the opened classes.
 */
public final class JavacAgent {

  /**
   * For the test suite only: skips publishing the hooks, so the woven classes find the system
   * property missing and exercise their pass-through fallback instead of the real decision.
   */
  private static final boolean SKIP_HOOKS = Boolean.getBoolean("glassbox.test.skipHookPublish");

  private static final List<String> COMPILER_PACKAGES =
      List.of(
          "com.sun.tools.javac.code",
          "com.sun.tools.javac.comp",
          "com.sun.tools.javac.tree",
          "com.sun.tools.javac.util");

  private JavacAgent() {}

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

  /**
   * The hooks stay in the loader of the agent, which sees {@code javax.lang.model}; javac reaches
   * them through method handles, so no class of the agent needs to be visible to it.
   */
  private static void install(Instrumentation instrumentation) {
    openCompiler(instrumentation, JavacAgent.class.getModule());
    if (!SKIP_HOOKS) {
      JavacHook.publish();
    }
    instrumentation.addTransformer(new JavacTransformer());
  }

  /**
   * The javac of the JDK is the module {@code jdk.compiler}; the hook reads its symbols and
   * environments, so their packages are opened to it. nb-javac is not a module and needs nothing.
   */
  private static void openCompiler(Instrumentation instrumentation, Module hook) {
    ModuleLayer.boot()
        .findModule("jdk.compiler")
        .ifPresent(compiler -> {
          Map<String, Set<Module>> opens = new HashMap<>();
          for (String name : COMPILER_PACKAGES) {
            opens.put(name, Set.of(hook));
          }
          instrumentation.redefineModule(compiler, Set.of(), Map.of(), opens, Set.of(), Map.of());
        });
  }
}
