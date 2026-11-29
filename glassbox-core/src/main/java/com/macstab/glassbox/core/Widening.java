/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.util.Comparator;

import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.Visibility;

/**
 * One element whose access was widened.
 *
 * @param element the display name of the element
 * @param kind the element kind
 * @param from the visibility in the original class file
 * @param to the visibility in the transformed class file
 * @param origin where the request comes from: {@code @GlassBox} on the element or on its type
 * @param reason the reason given in the declaration, may be empty
 */
public record Widening(
    String element,
    ElementKind kind,
    Visibility from,
    Visibility to,
    String origin,
    String reason) {

  /** Orders widenings by element, for deterministic reports. */
  public static final Comparator<Widening> ORDER =
      Comparator.comparing(Widening::element).thenComparing(Widening::kind);
}
