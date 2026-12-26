/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Governance data for a {@link GlassBox} element that must not end up in published artifacts.
 *
 * <p>The annotation has {@link RetentionPolicy#SOURCE} retention: javac discards it, so risk
 * ratings and ticket ids never reach a class file. It is optional, unless the policy lists {@code
 * requiredAudit}: then the javac plugin and the IDE declaration checks read it from the source and
 * report a missing or empty audit as GB0108.
 *
 * <pre>{@code
 * @GlassBox("rate cache must be reset per scenario")
 * @GlassBoxAudit(risk = GlassBoxAudit.HIGH, ticket = "PAY-812")
 * private final Map<String, Rate> cache = new HashMap<>();
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.SOURCE)
@Target({
  ElementType.TYPE,
  ElementType.FIELD,
  ElementType.METHOD,
  ElementType.CONSTRUCTOR,
  ElementType.RECORD_COMPONENT
})
public @interface GlassBoxAudit {

  /** Risk level: not rated. */
  int UNRATED = 0;

  /** Risk level: low. */
  int LOW = 1;

  /** Risk level: medium. */
  int MEDIUM = 2;

  /** Risk level: high. */
  int HIGH = 3;

  /** Risk level: critical. */
  int CRITICAL = 4;

  /**
   * The risk level, from {@link #UNRATED} to {@link #CRITICAL}.
   *
   * @return the risk level
   */
  int risk() default UNRATED;

  /**
   * A ticket id for traceability, for example {@code "PAY-812"}.
   *
   * @return the ticket id, or an empty string
   */
  String ticket() default "";
}
