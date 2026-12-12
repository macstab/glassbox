/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

/**
 * The marker {@link ClassRewriter} writes into every class it opens: a {@code
 * RuntimeInvisibleAnnotations} entry of an annotation type that does not exist at runtime. The JVM
 * and reflection ignore it; {@link com.macstab.glassbox.core.LeakVerifier} finds an opened copy by
 * it, wherever a packaging tool put the class and however it relocated or instrumented it.
 *
 * <p>The marker is recognised by its simple name, so a relocated marker type still matches.
 */
public final class OpenedMarker {

  /** The simple name of the marker type. */
  public static final String SIMPLE_NAME = "GlassBoxOpened";

  /** The descriptor of the marker annotation as the transformer writes it. */
  public static final String DESCRIPTOR = "Lcom/macstab/glassbox/internal/" + SIMPLE_NAME + ";";

  private OpenedMarker() {}

  /**
   * Tells whether an annotation descriptor is the marker, in whatever package it is found.
   *
   * @param descriptor the annotation descriptor, for example {@code Lcom/acme/GlassBoxOpened;}
   * @return {@code true} for the marker
   */
  public static boolean isMarker(String descriptor) {
    return descriptor.equals("L" + SIMPLE_NAME + ";")
        || descriptor.endsWith("/" + SIMPLE_NAME + ";");
  }
}
