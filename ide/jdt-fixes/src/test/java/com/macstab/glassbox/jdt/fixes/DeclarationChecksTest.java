/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.jdt.fixes.DeclarationChecks.Problem;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;

/** The declaration checks of the build, in the editor, on the Eclipse DOM. */
class DeclarationChecksTest {

  @TempDir Path dir;

  @Test
  void aBlankReasonIsAnErrorWithTheDefaultPolicy() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Calc {
                  @GlassBox("") private int blank;
                  @GlassBox private int bare;
                  @GlassBox("because") private int fine;
                }
                """)
            .parse();

    assertThat(messages(workspace, "main/com/acme/Calc.java", false))
        .filteredOn(message -> message.startsWith("ERROR [GB0112]"))
        .hasSize(2);
  }

  @Test
  void glassBoxInMainCodeIsCheckedWithTheRulesOfTheBuild() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox("why")
                class Calc {
                  @GlassBox("why") private int state;
                  @GlassBox("why") public int visible() { return 1; }
                }
                """)
            .main(
                "com/acme/Color.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                enum Color { RED; @GlassBox("why") private Color() {} }
                """)
            .main(
                "com/acme/Misplaced.java",
                """
                package com.acme;
                class Misplaced { @com.macstab.glassbox.api.GlassBoxFor(reason = "why") Object client; }
                """)
            .parse();

    assertThat(messages(workspace, "main/com/acme/Calc.java", false))
        .satisfiesExactly(
            m -> assertThat(m).startsWith("INFO [GB0111]").contains("constructors = true"),
            m -> assertThat(m).startsWith("WARN [GB0102]"));
    assertThat(messages(workspace, "main/com/acme/Color.java", false))
        .singleElement()
        .satisfies(m -> assertThat(m).startsWith("ERROR [GB0101]"));
    assertThat(messages(workspace, "main/com/acme/Misplaced.java", false))
        .singleElement()
        .satisfies(m -> assertThat(m).startsWith("ERROR [GB0212]"));
  }

  @Test
  void anyUseOfTheTestApiInMainCodeIsReportedWithTheMessageOfTheBuild() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Shop.java",
                """
                package com.acme;
                import com.macstab.glassbox.api.Conflict;
                class Shop {
                  Conflict conflict = Conflict.FRAMEWORK;
                  Object qualified = com.macstab.glassbox.api.Conflict.OVERRIDE;
                }
                """)
            .parse();
    String message =
        "ERROR [GB0212] com.macstab.glassbox.api.Conflict: is GlassBox's test API; use it in test"
            + " code only, main code ships with the product";

    assertThat(messages(workspace, "main/com/acme/Shop.java", false))
        .containsExactly(message, message, message);
  }

  @Test
  void theTestApiIsFreeToUseInTestCode() {
    Workspace workspace =
        new Workspace(dir)
            .main("com/acme/Shop.java", "package com.acme;\nclass Shop {}\n")
            .test(
                "com/acme/ShopTest.java",
                """
                package com.acme;
                import com.macstab.glassbox.api.Conflict;
                class ShopTest { Conflict conflict = Conflict.FRAMEWORK; }
                """)
            .parse();

    assertThat(messages(workspace, "test/com/acme/ShopTest.java", true)).isEmpty();
  }

  @Test
  void glassBoxForInTestCodeIsCheckedAgainstTheTarget() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "com/acme/sdk/Base.java",
                    "package com.acme.sdk; public class Base { private int inheritedOnly; }",
                    "com/acme/sdk/Client.java",
                    "package com.acme.sdk; public class Client extends Base { private int retries; private void reset() {} }"))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(reason = "why", methods = "reset", fields = "retries") Client fine;
                  @GlassBoxFor(reason = "why", methods = "missing") Client nothing;
                  @GlassBoxFor(reason = "why", fields = "inheritedOnly") Client parent;
                  @GlassBoxFor(reason = "why", fields = "inheritedOnly", inherited = true) Client inherited;
                  @GlassBoxFor(reason = "why") String jdk;
                  void local() {
                    @GlassBoxFor(reason = "why") var client = new Client();
                  }
                }
                """)
            .parse("com.acme.sdk.Client", "com.acme.sdk.Base");

    assertThat(messages(workspace, "test/com/acme/ClientTest.java", true))
        .satisfiesExactly(
            m ->
                assertThat(m)
                    .isEqualTo(
                        "ERROR [GB0203] com.acme.ClientTest.nothing: methods pattern \"missing\" matches nothing in"
                            + " Client"),
            m ->
                assertThat(m)
                    .startsWith(
                        "ERROR [GB0207] com.acme.ClientTest.parent: fields pattern \"inheritedOnly\""),
            m ->
                assertThat(m)
                    .isEqualTo(
                        "ERROR [GB0204] com.acme.ClientTest.jdk: java.lang.String is a JDK class; JDK classes cannot"
                            + " be opened"),
            m ->
                assertThat(m)
                    .startsWith(
                        "ERROR [GB0204] com.acme.ClientTest.client: @GlassBoxFor needs the declared type"));
  }

  @Test
  void aConstructorsPatternThatMatchesNoConstructorOfTheTargetIsReported() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "com/acme/sdk/Base.java",
                    "package com.acme.sdk; public class Base { protected Base(long id) {} }",
                    "com/acme/sdk/Client.java",
                    "package com.acme.sdk; public class Client extends Base {"
                        + " private Client(int retries, String... names) { super(1L); } }"))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(reason = "why", constructors = "\\\\(int, java\\\\.lang\\\\.String\\\\[\\\\]\\\\)") Client fine;
                  @GlassBoxFor(reason = "why", constructors = "\\\\(long\\\\)") Client inherited;
                }
                """)
            .parse("com.acme.sdk.Client", "com.acme.sdk.Base");

    assertThat(messages(workspace, "test/com/acme/ClientTest.java", true))
        .containsExactly(
            "ERROR [GB0203] com.acme.ClientTest.inherited: constructors pattern \"\\(long\\)\" matches"
                + " nothing in Client");
  }

  @Test
  void anInvalidPatternIsReportedOnceAsInvalidAndNotAsMatchingNothing() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "com/acme/sdk/Client.java",
                    "package com.acme.sdk; public class Client { private void reset() {} }"))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(reason = "why", methods = "[") Client broken;
                }
                """)
            .parse("com.acme.sdk.Client");

    assertThat(messages(workspace, "test/com/acme/ClientTest.java", true))
        .singleElement()
        .asString()
        .startsWith("ERROR [GB0105]");
  }

  @Test
  void anEnumHasNoConstructorToOpen() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "com/acme/sdk/Mode.java",
                    "package com.acme.sdk; public enum Mode { FAST(1); Mode(int speed) {} }"))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Mode;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(reason = "why", constructors = ".*") Mode mode;
                }
                """)
            .parse("com.acme.sdk.Mode");

    assertThat(messages(workspace, "test/com/acme/ClientTest.java", true))
        .containsExactly(
            "ERROR [GB0203] com.acme.ClientTest.mode: constructors pattern \".*\" matches nothing in"
                + " Mode");
  }

  @Test
  void glassBoxInTestCodeAndGlassBoxForInTestCodeAreNotMainCodeProblems() {
    Workspace workspace =
        new Workspace(dir)
            .test(
                "com/acme/Helper.java",
                """
                package com.acme;
                class Helper { @com.macstab.glassbox.GlassBox private int x; }
                """)
            .parse();

    assertThat(messages(workspace, "test/com/acme/Helper.java", true)).isEmpty();
  }

  @Test
  void opensMembersMarkedLikeIntelliJsGutterIcons() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Calc {
                  @GlassBox("the cache is reset per test") private int state;
                  @GlassBox("why") private int step() { return 1; }
                  private int hidden;
                }
                """)
            .parse();
    String source = workspace.source("main/com/acme/Calc.java");

    assertThat(DeclarationChecks.opened(workspace.unit("main/com/acme/Calc.java")))
        .extracting(o -> source.substring(o.start(), o.start() + o.length()), o -> o.message())
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                "state", "Opened for tests by @GlassBox: the cache is reset per test"),
            org.assertj.core.groups.Tuple.tuple("step", "Opened for tests by @GlassBox: why"));
  }

  @Test
  void theTestApiInMainCodeIsNotReportedWhenThePolicyTurnsTheRuleOff() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Shop.java",
                """
                package com.acme;
                import com.macstab.glassbox.api.Conflict;
                class Shop { Conflict conflict = Conflict.FRAMEWORK; }
                """)
            .parse();
    Policy off = Policy.builder().severity(RuleId.GB0212, Severity.NONE).build();

    assertThat(
            DeclarationChecks.check(
                workspace.unit("main/com/acme/Shop.java"), false, workspace, off))
        .isEmpty();
  }

  @Test
  void marksEnumConstantsAndRecordComponentsButNotParameters() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Color.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                enum Color { @GlassBox("why") RED }
                """)
            .main(
                "com/acme/Point.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                record Point(@GlassBox("why") int x) {
                  void move(@GlassBox("why") int by) {}
                }
                """)
            .parse();

    assertThat(DeclarationChecks.opened(workspace.unit("main/com/acme/Color.java")))
        .extracting(DeclarationChecks.Opened::message)
        .containsExactly("Opened for tests by @GlassBox: why");
    String point = workspace.source("main/com/acme/Point.java");
    assertThat(DeclarationChecks.opened(workspace.unit("main/com/acme/Point.java")))
        .extracting(o -> point.substring(o.start(), o.start() + o.length()))
        .containsExactly("x");
  }

  @Test
  void anAuditWhoseValueCannotBeResolvedIsNotReportedAsMissing() {
    Policy audited = Policy.builder().requiredAudit(List.of("risk", "ticket")).build();
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                import com.macstab.glassbox.GlassBoxAudit;
                class Calc {
                  @GlassBoxAudit(risk = Missing.LEVEL, ticket = "T-1") @GlassBox("why") private int unreadable;
                  @GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = "T-1") @GlassBox("why") private int audited;
                  @GlassBox("why") private int none;
                }
                """)
            .parse();

    assertThat(
            DeclarationChecks.check(
                    workspace.unit("main/com/acme/Calc.java"), false, workspace, audited)
                .stream()
                .filter(p -> p.message().startsWith("[GB0108]"))
                .toList())
        .hasSize(1);
  }

  @Test
  void theAuditOfARecordComponentIsReadFromTheComponentPastUnresolvedAnnotations() {
    Policy audited = Policy.builder().requiredAudit(List.of("risk")).build();
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Point.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                import com.macstab.glassbox.GlassBoxAudit;
                record Point(
                    @Missing @GlassBox("why") int x,
                    @String @GlassBox("why") int z,
                    @GlassBoxAudit(risk = GlassBoxAudit.LOW) @GlassBox("why") int y) {}
                """)
            .parse();

    assertThat(
            DeclarationChecks.check(
                    workspace.unit("main/com/acme/Point.java"), false, workspace, audited)
                .stream()
                .map(Problem::message))
        .satisfiesExactly(
            m -> assertThat(m).startsWith("[GB0108] com.acme.Point.x:"),
            m -> assertThat(m).startsWith("[GB0108] com.acme.Point.z:"));
  }

  @Test
  void glassBoxForNamesEachKindOfDeclarationAndExplainsAMissingOrInvalidTarget() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "com/acme/sdk/Client.java",
                    "package com.acme.sdk; public class Client { private int retries; }"))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.Conflict;
                import com.macstab.glassbox.api.GlassBoxFor;
                @GlassBoxFor(reason = "why") class ClientTest {
                  static final String WHY = "why";
                  @GlassBoxFor Client marker;
                  @GlassBoxFor("why") Client single;
                  @GlassBoxFor(WHY) Client constant;
                  @GlassBoxFor(reason = "why", methods = true) Client notAString;
                  @GlassBoxFor(reason = "why") int primitive;
                  @GlassBoxFor(reason = "why") void onMethod() {}
                  @GlassBoxFor(accept = Conflict.FRAMEWORK, fields = "retries") Client noReason;
                  void parameter(@GlassBoxFor(reason = "why") String p) {
                    for (@GlassBoxFor(reason = "why") String s = ""; ; ) {}
                  }
                  void local() {
                    @GlassBoxFor(typeName = "com.acme.Nope") class Local {}
                    class Holder { @GlassBoxFor(reason = "why") String inLocal; }
                  }
                }
                @GlassBoxFor(typeName = "com.acme.Nope") class Other {}
                """)
            .parse("com.acme.sdk.Client");

    assertThat(messages(workspace, "test/com/acme/ClientTest.java", true))
        .containsExactly(
            "ERROR [GB0103] com.acme.ClientTest: @GlassBoxFor on a test class needs type = X.class"
                + " or typeName = \"...\"",
            "ERROR [GB0112] @GlassBoxFor: a reason is required: add reason = \"why the test needs"
                + " this\"",
            "ERROR [GB0112] @GlassBoxFor: a reason is required: add reason = \"why the test needs"
                + " this\"",
            "ERROR [GB0205] com.acme.ClientTest.constant: value must be a literal: GlassBox reads"
                + " the declarations before the tests compile",
            "ERROR [GB0205] com.acme.ClientTest.notAString: value must be a literal: GlassBox reads"
                + " the declarations before the tests compile",
            "ERROR [GB0204] com.acme.ClientTest.primitive: @GlassBoxFor opens classes; int is not a"
                + " class type",
            "ERROR [GB0103] @GlassBoxFor: @GlassBoxFor on a test class needs type = X.class or"
                + " typeName = \"...\"",
            "ERROR [GB0110] @GlassBoxFor: accept requires a reason; add reason = \"...\"",
            "ERROR [GB0204] com.acme.ClientTest.p: java.lang.String is a JDK class; JDK classes"
                + " cannot be opened",
            "ERROR [GB0204] com.acme.ClientTest.s: java.lang.String is a JDK class; JDK classes"
                + " cannot be opened",
            "ERROR [GB0204] @GlassBoxFor: com.acme.Nope is not on the test classpath",
            "ERROR [GB0204] com.acme.ClientTest.inLocal: java.lang.String is a JDK class; JDK"
                + " classes cannot be opened",
            "ERROR [GB0204] com.acme.Other: com.acme.Nope is not on the test classpath");
  }

  @Test
  void aUnitConcernsTheChecksIfItNamesGlassBoxOrTheTestApiPackage() {
    assertThat(DeclarationChecks.concerns("@GlassBox(\"why\") class Calc {}")).isTrue();
    // Main code that uses the test API names its package, not necessarily the word GlassBox.
    assertThat(DeclarationChecks.concerns("import com.macstab.glassbox.api.Conflict;")).isTrue();
    assertThat(DeclarationChecks.concerns("class Calc {}")).isFalse();
  }

  private static List<String> messages(Workspace workspace, String path, boolean test) {
    return DeclarationChecks.check(workspace.unit(path), test, workspace, Policy.defaults())
        .stream()
        .map(p -> p.severity() + " " + p.message())
        .toList();
  }

  @SuppressWarnings("unused")
  private static final Severity SEVERITY = Severity.ERROR;
}
