/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

import org.jspecify.annotations.Nullable;

/** Hands the classes of the Eclipse compiler to {@link VisibilityWeaver}. */
public final class WeavingTransformer implements ClassFileTransformer {

  @FunctionalInterface
  private interface Weaver {
    byte @Nullable [] weave(String className, byte[] bytes);
  }

  /** Creates the transformer; {@link GlassBoxAgent} loads it from the bootstrap class path. */
  public WeavingTransformer() {}

  @Override
  public byte @Nullable [] transform(
      @Nullable ClassLoader loader,
      String className,
      @Nullable Class<?> classBeingRedefined,
      @Nullable ProtectionDomain protectionDomain,
      byte[] classfileBuffer) {
    try {
      // One class may need several weavers (SourceTypeBinding: visibility and the scope guard).
      byte[] bytes = classfileBuffer;
      boolean changed = false;
      for (Weaver weaver :
          new Weaver[] {VisibilityWeaver::weave, ProblemWeaver::weave, ScopeGuardWeaver::weave}) {
        byte[] woven = weaver.weave(className, bytes);
        if (woven != null) {
          bytes = woven;
          changed = true;
        }
      }
      return changed ? bytes : null;
    } catch (RuntimeException e) {
      // Never break the compiler: without the hook it reports the usual access errors.
      System.err.println("GlassBox: cannot instrument " + className + ": " + e);
      return null;
    }
  }
}
