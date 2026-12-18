/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.Json;
import com.macstab.glassbox.rules.OpenedElements;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.Visibility;

class LibraryReportTest {

  private static final Diagnostic WARNING =
      new Diagnostic(RuleId.GB0304, Severity.WARN, "sdk.jar", "signature removed");
  private static final Diagnostic ERROR =
      new Diagnostic(RuleId.GB0106, Severity.ERROR, "com.acme.sdk.Secret", "denied");
  private static final Widening WIDENING =
      new Widening(
          "com.acme.sdk.Client.reset()",
          ElementKind.METHOD,
          Visibility.PRIVATE,
          Visibility.PUBLIC,
          "@GlassBoxFor in com.acme.ClientTest",
          "");

  @Test
  void hasErrorsOnlyWithAnErrorSeverityDiagnostic() {
    LibraryReport withoutErrors =
        new LibraryReport(List.of(), List.of(), List.of(WARNING), OpenedElements.EMPTY, 0);
    LibraryReport withErrors =
        new LibraryReport(List.of(), List.of(), List.of(WARNING, ERROR), OpenedElements.EMPTY, 0);

    assertThat(withoutErrors.hasErrors()).isFalse();
    assertThat(withErrors.hasErrors()).isTrue();
  }

  @Test
  void filtersDiagnosticsBySeverity() {
    LibraryReport report =
        new LibraryReport(List.of(), List.of(), List.of(WARNING, ERROR), OpenedElements.EMPTY, 0);

    assertThat(report.diagnostics(Severity.WARN)).containsExactly(WARNING);
    assertThat(report.diagnostics(Severity.ERROR)).containsExactly(ERROR);
    assertThat(report.diagnostics(Severity.INFO)).isEmpty();
  }

  @Test
  void ordersWideningsAndDiagnosticsRegardlessOfInputOrder() {
    LibraryReport report =
        new LibraryReport(
            List.of(), List.of(WIDENING), List.of(ERROR, WARNING), OpenedElements.EMPTY, 0);

    assertThat(report.diagnostics()).containsExactly(ERROR, WARNING);
  }

  @Test
  void writesADeterministicJsonDocument() {
    LibraryReport report =
        new LibraryReport(
            List.of(
                new LibraryReport.Replacement(
                    Path.of("/libs/sdk.jar"), Path.of("/out/entries/000/sdk.jar"))),
            List.of(WIDENING),
            List.of(WARNING),
            OpenedElements.EMPTY,
            1234);

    String json = report.toJson();

    assertThat(json)
        .contains("\"replaced\"")
        .contains("sdk.jar -> sdk.jar")
        .contains("\"element\": \"com.acme.sdk.Client.reset()\"")
        .contains("\"from\": \"private\"")
        .contains("\"to\": \"public\"")
        .contains("\"rule\": \"GB0304\"")
        .contains("\"severity\": \"WARN\"")
        .doesNotContain("1234");
    assertThat(Json.parse(json)).isInstanceOf(Map.class);
  }
}
