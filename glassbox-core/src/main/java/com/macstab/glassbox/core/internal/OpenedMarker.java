/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core.internal;

/**
 * The marker {@link ClassRewriter} writes into every class it opens: a {@code
 * RuntimeInvisibleAnnotations} entry of an annotation type that does not exist at runtime. The JVM
 * and reflection ignore it; {@link com.macstab.glassbox.core.LeakVerifier} finds an opened copy by
 * it, wherever a packaging tool put the class and however it relocated or instrumented it.
 *
 * <p>The marker is recognised by the tail of its descriptor, so a marker type under a relocated
 * prefix still matches, while a user annotation of the same simple name does not.
 */
public final class OpenedMarker {

  /** The simple name of the marker type. */
  public static final String SIMPLE_NAME = "GlassBoxOpened";

  private static final String DESCRIPTOR_TAIL = "/macstab/glassbox/internal/" + SIMPLE_NAME + ";";

  /** The descriptor of the marker annotation as the transformer writes it. */
  public static final String DESCRIPTOR = "Lcom/macstab/glassbox/internal/" + SIMPLE_NAME + ";";

  private OpenedMarker() {}

  /**
   * Tells whether an annotation is the marker: an invisible one whose descriptor ends with the
   * marker's package path, under whatever prefix a relocation put in front of it.
   *
   * @param descriptor the annotation descriptor, for example {@code
   *     Lshaded/com/macstab/glassbox/internal/GlassBoxOpened;}
   * @param visible whether the annotation is runtime visible
   * @return {@code true} for the marker
   */
  public static boolean isMarker(String descriptor, boolean visible) {
    return !visible && descriptor.endsWith(DESCRIPTOR_TAIL);
  }
}
