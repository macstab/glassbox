/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/** Opened elements carrying framework annotations fail the build unless accepted. */
class FrameworkAnalysisTest {

  private static final Map<String, String> FRAMEWORK =
      Map.of(
          "org/springframework/stereotype/Service.java",
          """
          package org.springframework.stereotype;
          import java.lang.annotation.*;
          @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.TYPE)
          public @interface Service {}
          """,
          "org/springframework/transaction/annotation/Transactional.java",
          """
          package org.springframework.transaction.annotation;
          import java.lang.annotation.*;
          @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD)
          public @interface Transactional {}
          """,
          "com/fasterxml/jackson/annotation/JsonIgnore.java",
          """
          package com.fasterxml.jackson.annotation;
          import java.lang.annotation.*;
          @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.FIELD)
          public @interface JsonIgnore {}
          """);

  @Test
  void reportsAnnotationsOnTheElementAndOnItsClass(@TempDir Path dir) {
    Path classes =
        compile(
            dir,
            """
            package com.acme;
            import com.macstab.glassbox.GlassBox;
            import org.springframework.stereotype.Service;
            import org.springframework.transaction.annotation.Transactional;
            @Service
            public class Billing {
              @GlassBox("exercised by the test") @Transactional private void pay() {}
              @GlassBox("exercised by the test") private int retries;
            }
            """);

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::element)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(RuleId.GB0302, "com.acme.Billing.pay()"),
            org.assertj.core.groups.Tuple.tuple(RuleId.GB0302, "com.acme.Billing.retries"));
    assertThat(report.diagnostics().get(0).message())
        .contains("@org.springframework.transaction.annotation.Transactional")
        .contains("@org.springframework.stereotype.Service (on the class)");
  }

  @Test
  void acceptedFrameworkConflictsAreOpened(@TempDir Path dir) {
    Path classes =
        compile(
            dir,
            """
            package com.acme;
            import com.macstab.glassbox.GlassBox;
            import com.fasterxml.jackson.annotation.JsonIgnore;
            public class Dto {
              @GlassBox(value = "not serialized in tests", accept = GlassBox.FRAMEWORK)
              @JsonIgnore private String secretNote;
            }
            """);

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), Options.defaults());

    assertThat(report.hasErrors()).isFalse();
    assertThat(report.widenings())
        .singleElement()
        .extracting(Widening::element)
        .isEqualTo("com.acme.Dto.secretNote");
  }

  @Test
  void aForbiddenAcceptStillReportsTheFrameworkConflictWhenItsRuleIsLowered(@TempDir Path dir) {
    Path classes =
        compile(
            dir,
            """
            package com.acme;
            import com.macstab.glassbox.GlassBox;
            import com.fasterxml.jackson.annotation.JsonIgnore;
            public class Dto {
              @GlassBox(value = "not serialized in tests", accept = GlassBox.FRAMEWORK)
              @JsonIgnore private String secretNote;
            }
            """);
    Options lowered =
        Options.defaults()
            .withPolicy(
                Policy.builder().allowAccept(false).severity(RuleId.GB0104, Severity.WARN).build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), lowered);

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule)
        .containsExactlyInAnyOrder(RuleId.GB0104, RuleId.GB0302);
  }

  @Test
  void frameworkPackagesAreConfigurable(@TempDir Path dir) {
    Path classes =
        compile(
            dir,
            """
            package com.acme;
            import com.macstab.glassbox.GlassBox;
            @org.springframework.stereotype.Service
            public class Billing { @GlassBox("exercised by the test") private void pay() {} }
            """);
    Options none =
        Options.defaults().withPolicy(Policy.builder().frameworkPackages(List.of()).build());

    Report report = GlassBoxTransformer.transform(classes, dir.resolve("out"), none);

    assertThat(report.diagnostics()).isEmpty();
  }

  private static Path compile(Path dir, String source) {
    Map<String, String> sources = new HashMap<>(FRAMEWORK);
    sources.put("com/acme/Subject.java", source);
    String className = source.substring(source.indexOf("class ") + 6).split("[ {]")[0];
    sources.remove("com/acme/Subject.java");
    sources.put("com/acme/" + className + ".java", source);
    return Fixtures.compile(dir.resolve("main"), 17, sources);
  }
}
