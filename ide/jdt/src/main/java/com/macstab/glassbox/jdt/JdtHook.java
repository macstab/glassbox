/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;

import org.jspecify.annotations.Nullable;

import com.macstab.glassbox.agent.HookLoader;

/**
 * Called by the woven {@code canBeSeenBy} methods of the Eclipse compiler. Found by the woven class
 * through the system class loader, which loaded the agent; it reaches the compiler's objects
 * through reflection only.
 *
 * <p>If the compiler already allows an access, nothing happens. Otherwise {@link JdtAccess}
 * decides; any failure keeps the compiler's answer.
 *
 * <p>The woven classes reach the hooks through the method handles of {@link #handles()}, in the
 * order of {@link #HOOKS}; see {@link VisibilityWeaver}. Eclipse and the Java language server of VS
 * Code run the compiler in an OSGi bundle, whose class loader does not delegate to the system class
 * loader that loaded the agent, so the woven classes cannot name this class directly and look it up
 * by reflection instead ({@link HookLoader}). The handles do not travel through the system
 * properties: NetBeans, among others, copies every system property as a {@code String}; only the
 * {@code String} marker {@link #KEY} goes there.
 */
public final class JdtHook {

  /**
   * The system property that marks the agent as active, with the version of its jar as the value;
   * read by the Eclipse plugin, which offers to update an agent older than its own. Agents of
   * earlier releases published {@code "true"}.
   */
  public static final String KEY = "com.macstab.glassbox.jdt.hooks";

  /** The hooks, in the order of their handles. */
  static final List<String> HOOKS =
      List.of("field", "method", "type", "nestmate", "sealed", "superTypes", "memberType");

  private static volatile MethodHandle @Nullable [] handles;

  private JdtHook() {}

  /**
   * The method handles of the hooks, called by the woven classes of the compiler.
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
        created[i] = MethodHandles.lookup().findStatic(JdtHook.class, HOOKS.get(i), type);
      }
    } catch (ReflectiveOperationException e) {
      throw new IllegalStateException("GlassBox: the hooks are missing", e);
    }
    handles = created;
    System.setProperty(KEY, version);
  }

  /**
   * Visibility of a field.
   *
   * @param visible the compiler's answer
   * @param binding the {@code FieldBinding}
   * @param scope the {@code Scope} of the access
   * @return the answer with GlassBox
   */
  public static boolean field(boolean visible, Object binding, Object scope) {
    return visible || decide(binding, scope);
  }

  /**
   * Visibility of a method or constructor.
   *
   * @param visible the compiler's answer
   * @param binding the {@code MethodBinding}
   * @param scope the {@code Scope} of the access
   * @return the answer with GlassBox
   */
  public static boolean method(boolean visible, Object binding, Object scope) {
    return visible || decide(binding, scope);
  }

  /**
   * Visibility of a type.
   *
   * @param visible the compiler's answer
   * @param binding the {@code ReferenceBinding}
   * @param scope the {@code Scope} of the access
   * @return the answer with GlassBox
   */
  public static boolean type(boolean visible, Object binding, Object scope) {
    return visible || decide(binding, scope);
  }

  /**
   * Visibility of a member type reached through its enclosing type, as in {@code new
   * Outer.Inner()}: the compiler asks {@code canBeSeenBy(receiverType, invocationType)}, without a
   * scope; the scope is the one of the invoking type.
   *
   * @param visible the compiler's answer
   * @param binding the {@code ReferenceBinding} of the member type
   * @param invocationType the {@code ReferenceBinding} of the type that refers to it
   * @return the answer with GlassBox
   */
  public static boolean memberType(boolean visible, Object binding, Object invocationType) {
    if (visible || invocationType == null) {
      return visible;
    }
    try {
      Object scope = JdtBindings.field(invocationType, "scope");
      return scope != null && decide(binding, scope);
    } catch (RuntimeException | LinkageError e) {
      if (DEBUG) {
        e.printStackTrace();
      }
      return false;
    }
  }

  /**
   * Nest membership for generated code. An access GlassBox allowed is compiled as a direct access,
   * like one between nestmates; otherwise the compiler would generate an accessor method in the
   * declaring class, which a class from a jar does not allow. Visibility checks do not ask this.
   *
   * @param nestmates the compiler's answer
   * @param self the {@code SourceTypeBinding} that accesses
   * @param other the {@code ReferenceBinding} that declares the member
   * @return the answer with GlassBox
   */
  public static boolean nestmate(boolean nestmates, Object self, Object other) {
    if (nestmates) {
      return true;
    }
    try {
      return JdtAccess.isAllowedPair(self, other);
    } catch (RuntimeException | LinkageError e) {
      if (DEBUG) {
        e.printStackTrace();
      }
      return false;
    }
  }

  /**
   * A problem about extending a sealed type.
   *
   * @param unused always {@code false}; keeps the signature of the other hooks
   * @param sealed the {@code TypeBinding} of the sealed type
   * @param reporter the {@code ProblemReporter}
   * @return {@code true} to drop the problem
   */
  public static boolean sealed(boolean unused, Object sealed, Object reporter) {
    try {
      return JdtAccess.dropsSealedProblem(sealed, reporter);
    } catch (RuntimeException | LinkageError e) {
      if (DEBUG) {
        e.printStackTrace();
      }
      return false;
    }
  }

  /**
   * Completes {@code setSuperClass} or {@code setSuperInterfaces} after the defect of ECJ described
   * in {@link ScopeGuardWeaver}.
   *
   * @param unused always {@code false}; keeps the signature of the other hooks
   * @param superTypes the {@code ReferenceBinding} or {@code ReferenceBinding[]} being set
   * @param binding the {@code SourceTypeBinding}
   * @return {@code true} if the defect caused the failure and the rest of the method was done
   */
  public static boolean superTypes(boolean unused, Object superTypes, Object binding) {
    try {
      return JdtAccess.completeSuperTypes(superTypes, binding);
    } catch (RuntimeException | LinkageError e) {
      if (DEBUG) {
        e.printStackTrace();
      }
      return false;
    }
  }

  /** {@code -Dglassbox.debug=true} prints every decision and failure to standard error. */
  private static final boolean DEBUG = Boolean.getBoolean("glassbox.debug");

  private static boolean decide(Object binding, Object scope) {
    try {
      boolean allowed = JdtAccess.allows(binding, scope);
      if (DEBUG) {
        System.err.println("GlassBox: " + (allowed ? "allowed " : "denied ") + binding);
      }
      return allowed;
    } catch (RuntimeException | LinkageError e) {
      if (DEBUG) {
        System.err.println("GlassBox: failed for " + binding);
        e.printStackTrace();
      }
      return false;
    }
  }
}
