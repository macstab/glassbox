/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

import org.jspecify.annotations.Nullable;

/** Hands the classes {@code Resolve}, {@code Log} and {@code Lower} of javac to their weavers. */
public final class JavacTransformer implements ClassFileTransformer {

  /** Creates the transformer; {@link JavacAgent} installs it. */
  public JavacTransformer() {}

  @Override
  public byte @Nullable [] transform(
      @Nullable Module module,
      @Nullable ClassLoader loader,
      String className,
      @Nullable Class<?> classBeingRedefined,
      @Nullable ProtectionDomain protectionDomain,
      byte[] classfileBuffer) {
    try {
      byte[] woven = ResolveWeaver.weave(className, classfileBuffer);
      if (woven == null) {
        woven = LogWeaver.weave(className, classfileBuffer);
      }
      return woven != null ? woven : LowerWeaver.weave(className, classfileBuffer);
    } catch (RuntimeException e) {
      // Never break the compiler: without the hook it reports the usual access errors.
      System.err.println("GlassBox: cannot instrument " + className + ": " + e);
      return null;
    }
  }
}
