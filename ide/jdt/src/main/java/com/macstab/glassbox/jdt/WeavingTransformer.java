/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

import org.jspecify.annotations.Nullable;

/** Hands the classes of the Eclipse compiler to {@link VisibilityWeaver}. */
public final class WeavingTransformer implements ClassFileTransformer {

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
      byte[] woven = VisibilityWeaver.weave(className, classfileBuffer);
      return woven != null ? woven : ProblemWeaver.weave(className, classfileBuffer);
    } catch (RuntimeException e) {
      // Never break the compiler: without the hook it reports the usual access errors.
      System.err.println("GlassBox: cannot instrument " + className + ": " + e);
      return null;
    }
  }
}
