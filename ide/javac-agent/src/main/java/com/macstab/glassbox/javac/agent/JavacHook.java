/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.agent.HookLoader;

/**
 * Called by the woven {@code Resolve.isAccessible} methods of javac. Found by the woven class
 * through the system class loader, which loaded the agent; it reaches javac's objects through
 * {@code javax.lang.model} and reflection only.
 *
 * <p>If javac already allows an access, nothing happens. Otherwise {@link JavacAccess} decides,
 * against the compiler API of the compiler that asks ({@link CompilerBridge}); any failure keeps
 * javac's answer. The woven class reaches the hooks through the method handles of {@link
 * #handles()}, in the order of {@link #HOOKS}; it looks this class up by reflection in the system
 * class loader, which loaded the agent ({@link HookLoader}).
 *
 * <p>Tools that run javac inside a module or plugin system of their own, such as NetBeans's module
 * class loaders, do not delegate to the system class loader, so javac cannot name this class
 * directly. The handles are not passed through the system properties either: NetBeans, among
 * others, copies every system property as a {@code String}; only the {@code String} marker {@link
 * #KEY} goes there.
 */
public final class JavacHook {

  /**
   * The system property that marks the agent as active, with the version of its jar as the value;
   * read by the NetBeans module, which offers to update an agent older than its own. Agents of
   * earlier releases published {@code "true"}.
   */
  public static final String KEY = "com.macstab.glassbox.javac.hooks";

  /** The hooks, in the order of their handles. */
  static final List<String> HOOKS = List.of("type", "member", "report");

  /** {@code -Dglassbox.debug=true} prints every decision and failure to standard error. */
  private static final boolean DEBUG = Boolean.getBoolean("glassbox.debug");

  private static volatile MethodHandle @Nullable [] handles;

  private JavacHook() {}

  /**
   * The method handles of the hooks, called by the woven classes of javac.
   *
   * @return the handles, or {@code null} before {@link #publish(String)}
   */
  public static MethodHandle @Nullable [] handles() {
    MethodHandle[] published = handles;
    return published == null ? null : published.clone();
  }

  /**
   * Creates the method handles of the hooks and sets {@link #KEY}; called by the agent.
   *
   * @param version the version of the agent jar
   */
  public static void publish(String version) {
    MethodType type =
        MethodType.methodType(boolean.class, boolean.class, Object.class, Object.class);
    MethodHandle[] created = new MethodHandle[HOOKS.size()];
    try {
      for (int i = 0; i < created.length; i++) {
        created[i] = MethodHandles.lookup().findStatic(JavacHook.class, HOOKS.get(i), type);
      }
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("GlassBox: the hooks are missing", e);
    }
    handles = created;
    System.setProperty(KEY, version);
  }

  /**
   * Visibility of a type.
   *
   * @param visible javac's answer
   * @param symbol the {@code TypeSymbol}
   * @param env the {@code Env} of the access
   * @return the answer with GlassBox
   */
  public static boolean type(boolean visible, Object symbol, Object env) {
    return visible || decide(symbol, env);
  }

  /**
   * Visibility of a field, method or constructor.
   *
   * @param visible javac's answer
   * @param symbol the {@code Symbol}
   * @param env the {@code Env} of the access
   * @return the answer with GlassBox
   */
  public static boolean member(boolean visible, Object symbol, Object env) {
    return visible || decide(symbol, env);
  }

  /**
   * A diagnostic javac is about to report.
   *
   * @param unused always {@code false}; keeps the signature of the other hooks
   * @param diagnostic the {@code JCDiagnostic}
   * @param log the {@code Log}
   * @return {@code true} to drop the diagnostic
   */
  public static boolean report(boolean unused, Object diagnostic, Object log) {
    try {
      boolean dropped = CompilerBridge.dropsDiagnostic(diagnostic);
      if (DEBUG && dropped) {
        System.err.println("GlassBox: dropped " + diagnostic);
      }
      return dropped;
    } catch (RuntimeException | LinkageError e) {
      if (DEBUG) {
        e.printStackTrace();
      }
      return false;
    }
  }

  private static boolean decide(Object symbol, Object env) {
    try {
      boolean allowed = CompilerBridge.allows(symbol, env);
      if (DEBUG) {
        System.err.println("GlassBox: " + (allowed ? "allowed " : "denied ") + symbol);
      }
      return allowed;
    } catch (RuntimeException | LinkageError e) {
      if (DEBUG) {
        System.err.println("GlassBox: failed for " + symbol);
        e.printStackTrace();
      }
      return false;
    }
  }
}
