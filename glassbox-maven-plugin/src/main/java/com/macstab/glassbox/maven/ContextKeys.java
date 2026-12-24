/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

/**
 * The keys of the values the GlassBox goals and the build extension hand to each other through the
 * Maven project's context ({@code MavenProject#setContextValue}); they live in the build process
 * only. One prefix, so no key can be mistaken for a user property such as {@code
 * glassbox.openedClasses}.
 */
final class ContextKeys {

  private static final String PREFIX = "com.macstab.glassbox.maven.";

  private ContextKeys() {}

  /** Project context key: the extension is active for this project. */
  static final String ACTIVE = PREFIX + "active";

  /**
   * Project context key: the build extension left this project alone, because every execution of
   * the plugin resolved {@code skip} to {@code true}. A goal that runs anyway with {@code skip =
   * false} names that conflict instead of a missing extension.
   */
  static final String SKIPPED = PREFIX + "skipped";

  /** Project context key: absolute path of the opened classes, set by {@link TransformMojo}. */
  static final String OPENED_CLASSES = PREFIX + "openedClasses";

  /**
   * Project context key: the {@link TransformMojo.Refresh} that opens the compiler output again if
   * it changed after {@link TransformMojo} copied it; set by {@link TransformMojo}, called by
   * {@link OutputDirectorySwitch} when test compilation starts.
   */
  static final String REFRESH = PREFIX + "refresh";

  /**
   * Project context key: the fingerprint {@link FingerprintMojo} computed in this build, read by
   * {@link TransformMojo} instead of recomputing one of its own; absent if {@code fingerprint} did
   * not run in this build (goal not bound, an inactive profile, or a skipped execution).
   */
  static final String FINGERPRINT = PREFIX + "fingerprint";

  /**
   * Project context key: the dependency files replaced by opened copies, original to copy, both
   * absolute; set by {@link TransformMojo}.
   */
  static final String REPLACED_ENTRIES = PREFIX + "replacedEntries";

  /**
   * Project context key: absolute path of the opened dependency copies, with the opened classes and
   * their originals in {@code opened/} and {@code original/}; set by {@link TransformMojo}.
   */
  static final String LIBRARIES = PREFIX + "libraries";

  /**
   * Project context key: {@code glassbox:transform} ran in this build but skipped itself (its own
   * {@code skip}, literal or resolved from an expression, possibly only on that execution); set by
   * {@link TransformMojo}. {@link OutputDirectorySwitch} then stays silent instead of reporting
   * that transform never ran.
   */
  static final String TRANSFORM_SKIPPED = PREFIX + "transformSkipped";

  /**
   * Project context key: why the JaCoCo execution data of a test run of this project could not be
   * translated (reasons joined by a newline); set by {@link CoverageTranslation}, reported by
   * {@link VerifyMojo} as a failure of this project, so the failure respects {@code --fail-at-end}
   * and fires the project's failure event, which a listener could not do by throwing.
   */
  static final String COVERAGE_FAILURE = PREFIX + "coverageFailure";

  /**
   * Project context key: the session uses Maven 4's concurrent builder; set with {@link #ACTIVE}
   * and read by {@link CoverageTranslation} to explain what it can only know from the builder.
   */
  static final String CONCURRENT_SESSION = PREFIX + "concurrentSession";

  /**
   * Project context key: {@link VerifyMojo} has run for this project. A coverage translation
   * failure that follows (Failsafe's {@code integration-test}, after the concurrent builder's
   * {@code after:package} leak check) can no longer fail the build and is logged as such.
   */
  static final String VERIFIED = PREFIX + "verified";
}
