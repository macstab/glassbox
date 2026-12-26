/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.Map;

/**
 * The parsed attributes of a {@code @GlassBoxAudit} annotation.
 *
 * <p>The annotation has source retention, so only the javac plugin can read it; it passes the raw
 * attribute values to {@link #parse}. Missing attributes take the annotation defaults.
 *
 * @param risk the risk level, {@code 0} is unrated
 * @param ticket the ticket id, may be empty
 */
public record GlassBoxAuditSpec(int risk, String ticket) {

  /** Binary name of the annotation type. */
  public static final String ANNOTATION_TYPE = "com.macstab.glassbox.GlassBoxAudit";

  /**
   * Parses raw attribute values.
   *
   * @param raw the attribute values by name; {@code risk} is a number, {@code ticket} a string
   * @return the parsed spec
   */
  public static GlassBoxAuditSpec parse(Map<String, ?> raw) {
    int risk = raw.get("risk") instanceof Number number ? number.intValue() : 0;
    String ticket = raw.get("ticket") instanceof String text ? text : "";
    return new GlassBoxAuditSpec(risk, ticket);
  }

  /**
   * Tells whether the element has a risk level.
   *
   * @return {@code true} if the risk is above unrated
   */
  public boolean rated() {
    return risk > 0;
  }

  /**
   * Tells whether the element names a ticket.
   *
   * @return {@code true} if the ticket is not blank
   */
  public boolean hasTicket() {
    return !ticket.isBlank();
  }
}
