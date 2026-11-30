/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

/**
 * Called by the woven {@code Resolve.isAccessible} methods of javac. Loaded from the bootstrap
 * class path; it reaches javac's objects through {@code javax.lang.model} and reflection only.
 *
 * <p>If javac already allows an access, nothing happens. Otherwise {@link JavacAccess} decides; any
 * failure keeps javac's answer. The woven class reaches the hooks through method handles in the
 * system properties, under {@link #KEY}, in the order of {@link #HOOKS}.
 *
 * <p>A boot-class-path class would not reliably reach the woven compiler either: tools that run
 * javac inside a module or plugin system of their own, such as NetBeans's module class loaders,
 * restrict boot delegation the same way OSGi does for Eclipse, so a class an agent only appended to
 * the bootstrap search path is not guaranteed to be visible there. {@code java.util.Properties},
 * like every other {@code java.*} type, is visible to every loader, so the system properties are
 * the one channel both sides can rely on.
 */
public final class JavacHook {

  /** The system property that holds the method handles of the hooks. */
  public static final String KEY = "com.macstab.glassbox.javac.hooks";

  /** The hooks, in the order of their handles. */
  static final List<String> HOOKS = List.of("type", "member", "report");

  /** {@code -Dglassbox.debug=true} prints every decision and failure to standard error. */
  private static final boolean DEBUG = Boolean.getBoolean("glassbox.debug");

  private JavacHook() {}

  /** Puts the method handles of the hooks into the system properties; called by the agent. */
  public static void publish() {
    MethodType type =
        MethodType.methodType(boolean.class, boolean.class, Object.class, Object.class);
    MethodHandle[] handles = new MethodHandle[HOOKS.size()];
    try {
      for (int i = 0; i < handles.length; i++) {
        handles[i] = MethodHandles.lookup().findStatic(JavacHook.class, HOOKS.get(i), type);
      }
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("GlassBox: the hooks are missing", e);
    }
    System.getProperties().put(KEY, handles);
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
      boolean dropped = JavacAccess.dropsDiagnostic(diagnostic);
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
      boolean allowed = JavacAccess.allows(symbol, env);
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
