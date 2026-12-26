/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/**
 * What the build tells about the findings of {@link LeakVerifier} and {@link TestApiVerifier}, and
 * whether it fails: the one place both build plugins take the headers and the decision from.
 *
 * <ul>
 *   <li>a leak ({@link RuleId#GB0601} and the like) fails the build while {@code failOnLeak} is
 *       set,
 *   <li>{@link RuleId#GB0603} (an artifact not checked) is no leak: it has its own header and fails
 *       no more than its severity says,
 *   <li>{@link RuleId#GB0604} (another version of a library class) counts with the leaks: a warning
 *       by default, so it fails nothing, and it fails the build only when its severity is set to
 *       {@code error} and {@code failOnLeak} is set,
 *   <li>{@link RuleId#GB0212} (the test API or engine in the main code) is no leak either: {@code
 *       failOnLeak} does not govern it, only the {@code allowGlassBoxInMain} switch does, which the
 *       caller applies by turning the findings into warnings first.
 * </ul>
 *
 * @param messages one message per header that has findings, in the order to report them; empty if
 *     there is nothing to report
 * @param fails whether the build fails
 */
public record LeakOutcome(List<String> messages, boolean fails) {

  private static final String NOT_CHECKED_HEADER = "GlassBox: artifacts not checked:\n  ";
  private static final String TEST_API_HEADER =
      "GlassBox: GlassBox's test API or engine is in the main code:";

  /**
   * Composes the messages and decides whether the build fails.
   *
   * @param findings the findings of the leak check, with those of the test API check, in any order
   * @param failOnLeak whether a leak fails the build ({@code glassbox.failOnLeak})
   * @return the messages to log or throw, and whether to throw
   */
  public static LeakOutcome of(List<Diagnostic> findings, boolean failOnLeak) {
    List<Diagnostic> testApi = findings.stream().filter(d -> d.rule() == RuleId.GB0212).toList();
    // GB0603 gets its own header, so a result that holds only GB0603 never reads as "opened
    // classes leaked" when none did.
    List<Diagnostic> notChecked = findings.stream().filter(d -> d.rule() == RuleId.GB0603).toList();
    List<Diagnostic> leaks =
        findings.stream()
            .filter(d -> d.rule() != RuleId.GB0212 && d.rule() != RuleId.GB0603)
            .toList();
    List<String> messages = new ArrayList<>(LeakVerifier.describeFindings(leaks));
    if (!notChecked.isEmpty()) {
      messages.add(
          NOT_CHECKED_HEADER
              + notChecked.stream().map(Diagnostic::format).collect(Collectors.joining("\n  ")));
    }
    if (!testApi.isEmpty()) {
      messages.add(
          TEST_API_HEADER
              + testApi.stream().map(d -> "\n  " + d.format()).collect(Collectors.joining()));
    }
    boolean fails = hasError(testApi) || (failOnLeak && (hasError(leaks) || hasError(notChecked)));
    return new LeakOutcome(List.copyOf(messages), fails);
  }

  private static boolean hasError(List<Diagnostic> diagnostics) {
    return diagnostics.stream().anyMatch(d -> d.severity() == Severity.ERROR);
  }
}
