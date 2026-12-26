/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.ConflictKind;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.OpenedElement;
import com.macstab.glassbox.rules.OpenedElements;
import com.macstab.glassbox.rules.Visibility;

class TestCodeCheckerTest {

  private static final String CLIENT =
      """
      package com.acme.sdk;

      public class Client {
        public void reset() {}
        public void run() { reset(); }
      }
      """;

  @TempDir Path dir;

  @Test
  void reportsDeclarationsTheScanCannotRead() {
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/ClientTest.java",
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        import com.macstab.glassbox.api.Visibility;
        import java.util.HashMap;

        @GlassBoxFor(reason = "exercised by the test", methods = "reset")
        class ClientTest {
          static final String NAME = "reset";

          @GlassBoxFor(reason = "exercised by the test", methods = NAME, visibility = Visibility.PACKAGE) Client constant;
          @GlassBoxFor(reason = "exercised by the test") HashMap<String, String> jdk;
          @GlassBoxFor(reason = "exercised by the test") ClientTest own;
          @GlassBoxFor(reason = "exercised by the test") int primitive;
          @GlassBoxFor(reason = "exercised by the test", type = Client.class) Client valid;

          void test() {
            @GlassBoxFor(reason = "exercised by the test") var inferred = new Client();
          }
        }
        """);

    PluginCompiler.Result result =
        PluginCompiler.compile(dir.resolve("test"), 17, sources, List.of(library()), true);

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(
            tuple(8L, "[GB0103]"),
            tuple(12L, "[GB0205]"),
            tuple(13L, "[GB0204]"),
            tuple(14L, "[GB0204]"),
            tuple(15L, "[GB0204]"),
            tuple(19L, "[GB0204]"));
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::message)
        .contains(
            "[GB0205] com.acme.ClientTest.constant: methods must be a literal: GlassBox reads the declarations"
                + " before the tests compile",
            "[GB0204] com.acme.ClientTest.jdk: java.util.HashMap is a JDK class; JDK classes cannot be opened",
            "[GB0204] com.acme.ClientTest.own: com.acme.ClientTest is compiled together with the tests; @GlassBoxFor"
                + " opens library classes",
            "[GB0204] com.acme.ClientTest.inferred: @GlassBoxFor needs the declared type; write the type instead of"
                + " var");
  }

  @Test
  void classLevelDeclarationsTheScanSkipsAreReported() {
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/ClientTest.java",
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;

        class ClientTest {
          @GlassBoxFor(reason = "r", type = Helper.class) static class OtherTest {}
          @GlassBoxFor(reason = "r", type = int.class) static class PrimitiveTest {}
          @GlassBoxFor(reason = "r", type = String[].class) static class ArrayTest {}
          @GlassBoxFor(reason = "r", type = java.util.HashMap.class) static class JdkTest {}
          @GlassBoxFor(reason = "r", typeName = " ") static class BlankTest {}
          @GlassBoxFor(reason = "r", type = Client.class) static class ValidTest {}
          @GlassBoxFor(reason = "r", typeName = "com.acme.sdk.Client") static class NamedTest {}

          static class Helper {}
        }
        """);

    PluginCompiler.Result result =
        PluginCompiler.compile(dir.resolve("test"), 17, sources, List.of(library()), true);

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(
            tuple(7L, "[GB0204]"),
            tuple(8L, "[GB0204]"),
            tuple(9L, "[GB0204]"),
            tuple(10L, "[GB0204]"),
            tuple(11L, "[GB0103]"));
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::message)
        .contains(
            "[GB0204] com.acme.ClientTest.OtherTest: com.acme.ClientTest.Helper is compiled"
                + " together with the tests; @GlassBoxFor opens library classes",
            "[GB0204] com.acme.ClientTest.PrimitiveTest: @GlassBoxFor opens classes; int is not a"
                + " class type",
            "[GB0204] com.acme.ClientTest.JdkTest: java.util.HashMap is a JDK class; JDK classes"
                + " cannot be opened");
  }

  @Test
  void anExplicitVoidTypeIsNoTargetAndAConstantTypeNameIsOnlyReportedAsNotALiteral() {
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/ClientTest.java",
        """
        package com.acme;

        import com.macstab.glassbox.api.GlassBoxFor;

        class ClientTest {
          static final String NAME = "com.acme.sdk.Client";

          @GlassBoxFor(reason = "r", type = void.class) static class VoidTest {}
          @GlassBoxFor(reason = "r", typeName = NAME) static class ConstantNameTest {}
          @GlassBoxFor(reason = "r", type = void.class, typeName = "com.acme.sdk.Client") static class NamedTest {}
        }
        """);

    PluginCompiler.Result result =
        PluginCompiler.compile(dir.resolve("test"), 17, sources, List.of(library()), true);

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                8L,
                "[GB0103] com.acme.ClientTest.VoidTest: @GlassBoxFor on a test class needs type ="
                    + " X.class or typeName = \"...\""),
            tuple(
                9L,
                "[GB0205] com.acme.ClientTest.ConstantNameTest: typeName must be a literal:"
                    + " GlassBox reads the declarations before the tests compile"));
  }

  private PluginCompiler.Result compileWithModuleImport(String declaration) {
    return compileWithModuleImport(
        "com/acme/ClientTest.java",
        "package com.acme;\n\n"
            + "import module com.acme.sdk;\n"
            + "import com.macstab.glassbox.api.GlassBoxFor;\n\n"
            + "class ClientTest {\n"
            + declaration
            + "\n}\n");
  }

  /**
   * Compiles one test file against the module {@code com.acme.sdk} on the module path and the class
   * {@code com.acme.Local} on the class path.
   */
  private PluginCompiler.Result compileWithModuleImport(String path, String source) {
    Map<String, String> library =
        Map.of(
            "module-info.java",
            "module com.acme.sdk { exports com.acme.sdk; exports com.acme.sdk.extra; }",
            "com/acme/sdk/Client.java",
            "package com.acme.sdk; public class Client {}",
            "com/acme/sdk/Box.java",
            "package com.acme.sdk; public class Box<T> {}",
            "com/acme/sdk/extra/Pool.java",
            "package com.acme.sdk.extra; public class Pool {}");
    Path modules = PluginCompiler.compile(dir.resolve("module"), 25, library, false).classes();
    Path classpath =
        PluginCompiler.compile(
                dir.resolve("classpath"),
                25,
                Map.of("com/acme/Local.java", "package com.acme; public class Local {}"),
                false)
            .classes();
    return PluginCompiler.compile(
        dir.resolve("test"),
        25,
        Map.of(path, source),
        List.of(classpath),
        List.of("--module-path", modules.toString(), "--add-modules", "com.acme.sdk"),
        true);
  }

  @Test
  @EnabledForJreRange(min = JRE.JAVA_25)
  void aTypeOnlyVisibleThroughAModuleImportIsReportedWithItsCause() {
    PluginCompiler.Result result =
        compileWithModuleImport("  @GlassBoxFor(reason = \"r\") Client client;");

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                7L,
                "[GB0204] com.acme.ClientTest.client: com.acme.sdk.Client is visible only through"
                    + " an import module declaration, which GlassBox cannot read before the tests"
                    + " compile; import the type by name"));
  }

  @Test
  @EnabledForJreRange(min = JRE.JAVA_25)
  void aQualifiedTypeBesideAModuleImportIsNotReported() {
    PluginCompiler.Result result =
        compileWithModuleImport("  @GlassBoxFor(reason = \"r\") com.acme.sdk.Client client;");

    assertThat(result.glassBox()).isEmpty();
  }

  @Test
  @EnabledForJreRange(min = JRE.JAVA_25)
  void namesTheScanResolvesBesideAModuleImportAreNotReported() {
    PluginCompiler.Result result =
        compileWithModuleImport(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import module com.acme.sdk;
            import com.acme.sdk.Client;
            import com.acme.sdk.extra.*;
            import com.macstab.glassbox.api.GlassBoxFor;

            class ClientTest {
              @java.lang.annotation.Target(java.lang.annotation.ElementType.TYPE_USE) @interface TA {}

              @GlassBoxFor(reason = "r") Client single;
              @GlassBoxFor(reason = "r") Pool onDemand;
              @GlassBoxFor(reason = "r") Local samePackage;
              @GlassBoxFor(reason = "r") com.acme.sdk.@TA Box<String> qualified;
              @GlassBoxFor(reason = "r") Box<String> parameterized;
            }
            """);

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                15L,
                "[GB0204] com.acme.ClientTest.parameterized: com.acme.sdk.Box is visible only"
                    + " through an import module declaration, which GlassBox cannot read before"
                    + " the tests compile; import the type by name"));
  }

  @Test
  @EnabledForJreRange(min = JRE.JAVA_25)
  void aTypeOnlyVisibleThroughAModuleImportIsReportedInTheDefaultPackage() {
    PluginCompiler.Result result =
        compileWithModuleImport(
            "ClientTest.java",
            """
            import module com.acme.sdk;
            import com.macstab.glassbox.api.GlassBoxFor;

            class ClientTest {
              @GlassBoxFor(reason = "r") Client client;
            }
            """);

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                5L,
                "[GB0204] ClientTest.client: com.acme.sdk.Client is visible only through an import"
                    + " module declaration, which GlassBox cannot read before the tests compile;"
                    + " import the type by name"));
  }

  @Test
  void aDeclarationOnARecordComponentIsCheckedOnceAndHasItsDeclaredType() {
    PluginCompiler.Result valid =
        PluginCompiler.compile(
            dir.resolve("valid"),
            17,
            Map.of(
                "com/acme/ClientTest.java",
                """
                package com.acme;

                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;

                record ClientTest(@GlassBoxFor(reason = "r") Client client) {}
                """),
            List.of(library()),
            true,
            "scope=test");
    PluginCompiler.Result compact =
        PluginCompiler.compile(
            dir.resolve("compact"),
            17,
            Map.of(
                "com/acme/ClientTest.java",
                """
                package com.acme;

                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;

                record ClientTest(@GlassBoxFor Client client) {
                  ClientTest {}
                }
                """),
            List.of(library()),
            true,
            "scope=test");

    assertSoftly(softly -> {
      softly.assertThat(valid.glassBox()).isEmpty();
      softly
          .assertThat(compact.glassBox())
          .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
          .containsExactly(tuple(6L, "[GB0112]"));
    });
  }

  @Test
  @EnabledForJreRange(min = JRE.JAVA_25)
  void aMemberTypeQualifiedByATypeOnlyVisibleThroughAModuleImportIsReported() throws IOException {
    Path modules =
        PluginCompiler.compile(
                dir.resolve("nested-module"),
                25,
                Map.of(
                    "module-info.java",
                    "module com.acme.sdk { exports com.acme.sdk; }",
                    "com/acme/sdk/Client.java",
                    "package com.acme.sdk; public class Client { public static class Session {} }"),
                false)
            .classes();
    String source =
        """
        package com.acme;

        import module com.acme.sdk;
        import com.macstab.glassbox.api.GlassBoxFor;

        class SessionTest {
          @GlassBoxFor(reason = "r") Client.Session session;
        }
        """;
    Path root = dir.resolve("scan");
    Path file = Files.createDirectories(root.resolve("com/acme")).resolve("SessionTest.java");
    Files.writeString(file, source);

    // The scan cannot resolve Client without reading the module import ...
    assertThat(DeclarationScanner.scan(List.of(root), List.of(file), List.of(modules))).isEmpty();
    // ... so the javac plugin must name the cause, as it does for a plain Session.
    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("nested-test"),
            25,
            Map.of("com/acme/SessionTest.java", source),
            List.of(),
            List.of("--module-path", modules.toString(), "--add-modules", "com.acme.sdk"),
            true);
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(tuple(7L, "[GB0204]"));
  }

  @Test
  void aTypeValueThatIsNoClassLiteralLeavesTheErrorToJavac() {
    for (String value :
        List.of("Client", "(Client.class)", "Client.class.getClass()", "Void.TYPE")) {
      PluginCompiler.Result result =
          PluginCompiler.compile(
              dir.resolve("type" + value.length()),
              17,
              Map.of(
                  "com/acme/ClientTest.java",
                  "package com.acme;\n\n"
                      + "import com.acme.sdk.Client;\n"
                      + "import com.macstab.glassbox.api.GlassBoxFor;\n\n"
                      + "@GlassBoxFor(type = "
                      + value
                      + ", reason = \"r\")\n"
                      + "class ClientTest {}\n"),
              List.of(library()),
              true,
              "scope=test");

      assertThat(result.success()).isFalse();
      assertThat(result.findings())
          .extracting(PluginCompiler.Finding::code)
          .doesNotContainNull()
          .isNotEmpty();
    }
  }

  @Test
  void aReasonThatIsNoLiteralIsOnlyReportedAsNotALiteral() {
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/ClientTest.java",
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;

        class ClientTest {
          static final String REASON = "retry counter is internal";

          @GlassBoxFor(reason = REASON) Client constant;
        }
        """);

    PluginCompiler.Result result =
        PluginCompiler.compile(dir.resolve("test"), 17, sources, List.of(library()), true);

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                9L,
                "[GB0205] com.acme.ClientTest.constant: reason must be a literal: GlassBox reads"
                    + " the declarations before the tests compile"));
  }

  @Test
  void anAcceptListWithoutAReasonNeedsAReason() {
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/ClientTest.java",
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.Conflict;
        import com.macstab.glassbox.api.GlassBoxFor;

        class ClientTest {
          @GlassBoxFor(accept = {Conflict.OVERRIDE}) Client accepted;
        }
        """);

    PluginCompiler.Result result =
        PluginCompiler.compile(dir.resolve("test"), 17, sources, List.of(library()), true);

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                8L,
                "[GB0110] com.acme.ClientTest.accepted: accept requires a reason; add reason ="
                    + " \"...\""));
  }

  @Test
  void everyDeclarationNeedsANonBlankReason() {
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/ClientTest.java",
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.Conflict;
        import com.macstab.glassbox.api.GlassBoxFor;

        class ClientTest {
          @GlassBoxFor Client missing;
          @GlassBoxFor(reason = "") Client empty;
          @GlassBoxFor(reason = "  ") Client blank;
          @GlassBoxFor(reason = "retry counter is internal") Client given;
          @GlassBoxFor(accept = Conflict.OVERRIDE) Client accepted;
          @GlassBoxFor(accept = {}) Client noAccept;
        }
        """);

    PluginCompiler.Result result =
        PluginCompiler.compile(dir.resolve("test"), 17, sources, List.of(library()), true);

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                8L,
                "[GB0112] com.acme.ClientTest.missing: a reason is required: add reason = \"why the test needs this\""),
            tuple(
                9L,
                "[GB0112] com.acme.ClientTest.empty: a reason is required: add reason = \"why the test needs this\""),
            tuple(
                10L,
                "[GB0112] com.acme.ClientTest.blank: a reason is required: add reason = \"why the test needs this\""),
            tuple(
                12L,
                "[GB0110] com.acme.ClientTest.accepted: accept requires a reason; add reason = \"...\""),
            tuple(
                13L,
                "[GB0112] com.acme.ClientTest.noAccept: a reason is required: add reason = \"why the test needs this\""));
  }

  @Test
  void testMethodsMustNotOverrideOpenedPrivateMethods() throws IOException {
    ElementInfo reset =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Client",
            "reset",
            "()V",
            Visibility.PRIVATE,
            ElementKind.CLASS,
            Set.of());
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/ClientTest.java",
        """
        package com.acme;

        import com.acme.sdk.Client;

        class ClientTest {
          Client spy = new Client() {
            @Override public void reset() {}
          };

          static class Fake extends Client {
            public void reset() {}
            public void other() {} public void reset(int times) {}
          }
        }
        """);

    PluginCompiler.Result conflict = compile(sources, reset, Set.of());
    PluginCompiler.Result accepted = compile(sources, reset, Set.of(ConflictKind.OVERRIDE));

    assertThat(conflict.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                7L,
                "[GB0301] com.acme.sdk.Client.reset(): opening this method changes virtual"
                    + " dispatch: com.acme.ClientTest.1 declares the same method and overrides it"
                    + " once it is opened. Rename the test method or accept OVERRIDE with a"
                    + " reason"),
            tuple(
                11L,
                "[GB0301] com.acme.sdk.Client.reset(): opening this method changes virtual"
                    + " dispatch: com.acme.ClientTest.Fake declares the same method and overrides"
                    + " it once it is opened. Rename the test method or accept OVERRIDE with a"
                    + " reason"));
    assertThat(accepted.glassBox()).isEmpty();
  }

  @Test
  void packagePrivateOpeningDoesNotOverrideAcrossPackages() throws IOException {
    ElementInfo reset =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Client",
            "reset",
            "()V",
            Visibility.PRIVATE,
            ElementKind.CLASS,
            Set.of());
    String source =
        """
        package com.acme;

        import com.acme.sdk.Client;

        class ClientTest {
          static class Fake extends Client {
            void reset() {}
          }
        }
        """;

    PluginCompiler.Result opened =
        compile(Map.of("com/acme/ClientTest.java", source), reset, Visibility.PACKAGE, Set.of());

    assertThat(opened.glassBox()).isEmpty();
  }

  @Test
  void aTestMethodThatAlreadyOverridesThroughTheOwnersPackageIsNotReported() throws IOException {
    ElementInfo reset =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Client",
            "reset",
            "()V",
            Visibility.PACKAGE,
            ElementKind.CLASS,
            Set.of());
    String client =
        """
        package com.acme.sdk;
        public class Client {
          void reset() {}
          public void run() { reset(); }
        }
        """;
    String test =
        """
        package com.acme;

        class ClientTest {
          interface Marker {}
          static class Fake extends com.acme.sdk.Mid implements Marker {
            public void reset() {}
          }
        }
        """;

    for (Map.Entry<String, String> mid :
        Map.of(
                "public",
                "package com.acme.sdk; public class Mid extends Client { public void reset() {} }",
                "protected",
                "package com.acme.sdk; public class Mid extends Client { protected void reset() {} }")
            .entrySet()) {
      Path work = Files.createDirectories(dir.resolve(mid.getKey()));
      PluginCompiler.Result result =
          compile(
              work,
              Map.of("com/acme/ClientTest.java", test),
              Map.of("com/acme/sdk/Client.java", client, "com/acme/sdk/Mid.java", mid.getValue()),
              reset);

      assertThat(result.glassBox()).as(mid.getKey()).isEmpty();
    }
  }

  @Test
  void aTestMethodIsStillReportedWhenNoClassInTheOwnersPackageOverridesBefore() throws IOException {
    ElementInfo reset =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Client",
            "reset",
            "()V",
            Visibility.PACKAGE,
            ElementKind.CLASS,
            Set.of());
    String client =
        """
        package com.acme.sdk;
        public class Client {
          void reset() {}
          public void run() { reset(); }
        }
        """;
    String test =
        """
        package com.acme;

        class ClientTest {
          interface Marker {}
          static class Fake extends %s.Mid implements Marker {
            public void reset() {}
          }
        }
        """;
    Map<String, Map<String, String>> libraries =
        Map.of(
            "package-private",
            Map.of(
                "com/acme/sdk/Client.java",
                client,
                "com/acme/sdk/Mid.java",
                "package com.acme.sdk; public class Mid extends Client { void reset() {} }"),
            "only an overload",
            Map.of(
                "com/acme/sdk/Client.java",
                client,
                "com/acme/sdk/Mid.java",
                "package com.acme.sdk; public class Mid extends Client { public void other() {} public void reset(int times) {} }"),
            "other package",
            Map.of(
                "com/acme/sdk/Client.java",
                client,
                "com/acme/mid/Mid.java",
                "package com.acme.mid; public class Mid extends com.acme.sdk.Client {"
                    + " public void reset() {} }"));

    int index = 0;
    for (Map.Entry<String, Map<String, String>> library : libraries.entrySet()) {
      Path work = Files.createDirectories(dir.resolve("still" + index++));
      String mid = library.getKey().equals("other package") ? "com.acme.mid" : "com.acme.sdk";
      PluginCompiler.Result result =
          compile(
              work,
              Map.of("com/acme/ClientTest.java", test.formatted(mid)),
              library.getValue(),
              reset);

      assertThat(result.glassBox()).as(library.getKey()).hasSize(1);
    }
  }

  @Test
  void testClassesMustNotTakeOverOpenedInterfaceMethods() throws IOException {
    ElementInfo reset =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Session",
            "reset",
            "()V",
            Visibility.PRIVATE,
            ElementKind.INTERFACE,
            Set.of());
    Map<String, String> library =
        Map.of(
            "com/acme/sdk/Session.java",
            """
            package com.acme.sdk;

            public interface Session {
              private void reset() {}
              default void run() { reset(); }
            }
            """,
            "com/acme/sdk/Base.java",
            "package com.acme.sdk;\npublic class Base implements Session {}\n");
    Map<String, String> sources =
        Map.of(
            "com/acme/SessionTest.java",
            """
            package com.acme;

            import com.acme.sdk.Base;
            import com.acme.sdk.Session;

            class SessionTest {
              static class Direct implements Session {
                public void reset() {}
              }

              static class Inherited extends Base {
                public void reset() {}
              }
            }
            """);

    PluginCompiler.Result conflict = compile(sources, library, reset, Visibility.PUBLIC, Set.of());

    assertThat(conflict.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                8L,
                "[GB0301] com.acme.sdk.Session.reset(): opening this method changes virtual"
                    + " dispatch: com.acme.SessionTest.Direct declares the same method and"
                    + " overrides it once it is opened. Rename the test method or accept OVERRIDE"
                    + " with a reason"),
            tuple(
                12L,
                "[GB0301] com.acme.sdk.Session.reset(): opening this method changes virtual"
                    + " dispatch: com.acme.SessionTest.Inherited declares the same method and"
                    + " overrides it once it is opened. Rename the test method or accept OVERRIDE"
                    + " with a reason"));
  }

  @Test
  void onlyTheOpenedMethodOfASupertypeIsReported() throws IOException {
    ElementInfo run =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Client",
            "run",
            "()V",
            Visibility.PRIVATE,
            ElementKind.CLASS,
            Set.of());
    String source =
        """
        package com.acme;

        import com.acme.sdk.Client;

        class ClientTest {
          static class Fake extends Client {
            public void reset() {}
            public void run() {}
          }
        }
        """;

    PluginCompiler.Result result =
        compile(Map.of("com/acme/ClientTest.java", source), run, Set.of());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 34))
        .containsExactly(tuple(8L, "[GB0301] com.acme.sdk.Client.run()"));
  }

  @Test
  void aStaticInterfaceMethodIsNotInheritedAndSoNotOverridden() throws IOException {
    ElementInfo reset =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Session",
            "reset",
            "()V",
            Visibility.PRIVATE,
            ElementKind.INTERFACE,
            Set.of(ElementInfo.Flag.STATIC));
    Map<String, String> library =
        Map.of(
            "com/acme/sdk/Session.java",
            """
            package com.acme.sdk;

            public interface Session {
              private static void reset() {}
              default void run() { reset(); }
            }
            """);
    Map<String, String> sources =
        Map.of(
            "com/acme/SessionTest.java",
            """
            package com.acme;

            import com.acme.sdk.Session;

            class SessionTest {
              static class Direct implements Session {
                public void reset() {}
              }
            }
            """);

    PluginCompiler.Result result = compile(sources, library, reset, Visibility.PUBLIC, Set.of());

    assertThat(result.success()).as(result.findings().toString()).isTrue();
    assertThat(result.glassBox()).isEmpty();
  }

  @Test
  void aCovariantOverrideOfAnOpenedMethodIsReported() throws IOException {
    ElementInfo value =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Client",
            "value",
            "()Ljava/lang/Object;",
            Visibility.PRIVATE,
            ElementKind.CLASS,
            Set.of());
    Map<String, String> library =
        Map.of(
            "com/acme/sdk/Client.java",
            "package com.acme.sdk;\npublic class Client { public Object value() { return null; } }\n");
    Map<String, String> sources =
        Map.of(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class ClientTest {
              static class Fake extends Client {
                public String value() { return ""; }
              }
            }
            """);

    PluginCompiler.Result result = compile(sources, library, value, Visibility.PUBLIC, Set.of());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 36))
        .containsExactly(tuple(7L, "[GB0301] com.acme.sdk.Client.value()"));
  }

  @Test
  void anOverrideThroughGenericErasureOfAnOpenedMethodIsReported() throws IOException {
    ElementInfo put =
        new ElementInfo(
            ElementKind.METHOD,
            "com.acme.sdk.Box",
            "put",
            "(Ljava/lang/Object;)V",
            Visibility.PRIVATE,
            ElementKind.CLASS,
            Set.of());
    Map<String, String> library =
        Map.of(
            "com/acme/sdk/Box.java",
            "package com.acme.sdk;\npublic class Box<T> { public void put(T value) {} }\n");
    Map<String, String> sources =
        Map.of(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Box;

            class ClientTest {
              static class Fake extends Box<String> {
                public void put(String value) {}
                public void put(int count) {}
              }
            }
            """);

    PluginCompiler.Result result = compile(sources, library, put, Visibility.PUBLIC, Set.of());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 34))
        .containsExactly(tuple(7L, "[GB0301] com.acme.sdk.Box.put(java"));
  }

  private PluginCompiler.Result compile(
      Map<String, String> sources, ElementInfo method, Set<ConflictKind> accept)
      throws IOException {
    return compile(sources, method, Visibility.PUBLIC, accept);
  }

  private PluginCompiler.Result compile(
      Map<String, String> sources, ElementInfo method, Visibility target, Set<ConflictKind> accept)
      throws IOException {
    return compile(sources, Map.of("com/acme/sdk/Client.java", CLIENT), method, target, accept);
  }

  private PluginCompiler.Result compile(
      Map<String, String> sources,
      Map<String, String> librarySources,
      ElementInfo method,
      Visibility target,
      Set<ConflictKind> accept)
      throws IOException {
    OpenedElements opened =
        OpenedElements.of(
            List.of(
                OpenedElement.glassBoxFor(
                    method,
                    target,
                    List.of(new OpenedElement.Grant("com.acme.ClientTest", Set.of(), Set.of())),
                    accept)));
    Path work = Files.createDirectories(dir.resolve(accept.isEmpty() ? "conflict" : "accepted"));
    Path access = Files.writeString(work.resolve("access.json"), opened.toJson());
    return PluginCompiler.compile(
        work, 17, sources, List.of(library(librarySources)), true, "access=" + access.toUri());
  }

  private PluginCompiler.Result compile(
      Path work,
      Map<String, String> sources,
      Map<String, String> librarySources,
      ElementInfo method)
      throws IOException {
    OpenedElements opened =
        OpenedElements.of(
            List.of(
                OpenedElement.glassBoxFor(
                    method,
                    Visibility.PUBLIC,
                    List.of(new OpenedElement.Grant("com.acme.ClientTest", Set.of(), Set.of())),
                    Set.of())));
    Path access = Files.writeString(work.resolve("access.json"), opened.toJson());
    Path classes = work.resolve("lib/classes");
    PluginCompiler.compile(work.resolve("lib"), 17, librarySources, false);
    return PluginCompiler.compile(
        work.resolve("test"), 17, sources, List.of(classes), true, "access=" + access.toUri());
  }

  private Path library() {
    return library(Map.of("com/acme/sdk/Client.java", CLIENT));
  }

  /** The library as a separate classpath entry, as the tests see it. */
  private Path library(Map<String, String> sources) {
    Path classes = dir.resolve("library/classes");
    if (!Files.isDirectory(classes)) {
      PluginCompiler.compile(dir.resolve("library"), 17, sources, false);
    }
    return classes;
  }

  private static final Map<String, String> SAFETY_NET_LIBRARY =
      Map.of(
          "com/acme/sdk/Grand.java",
          "package com.acme.sdk; public class Grand { public static class Inner { private int x; } }",
          "com/acme/sdk/Base.java",
          "package com.acme.sdk; public class Base extends Grand {}",
          "com/acme/sdk/Plain.java",
          "package com.acme.sdk; public class Plain { public int open; public void call() {} }",
          "com/acme/sdk/Mixed.java",
          """
          package com.acme.sdk;
          public class Mixed {
            private int hidden;
            public void call() {}
            private void secret() {}
            public Mixed() {}
            private Mixed(String... names) {}
            static class Nested {}
            public class Inner { private Inner(String name) {} }
          }
          """,
          "com/acme/sdk/Color.java",
          "package com.acme.sdk; public enum Color { RED }",
          "com/acme/sdk/Point.java",
          "package com.acme.sdk; public record Point(int x) {}",
          "com/acme/sdk/Hidden.java",
          "package com.acme.sdk; class Hidden {}");

  @Test
  void aDeclarationThatWouldOpenSomethingButGotNoOpeningIsReported() throws IOException {
    Path library =
        PluginCompiler.compile(dir.resolve("net-library"), 17, SAFETY_NET_LIBRARY, false).classes();
    Map<String, String> sources =
        Map.of(
            "com/acme/CasesTest.java",
            """
            package com.acme;

            import com.acme.sdk.*;
            import com.macstab.glassbox.api.GlassBoxFor;

            class CasesTest extends Base {
              static final String REASON = "r";
              @GlassBoxFor(reason = "r") Inner inheritedTwoLevelsUp;
              @GlassBoxFor(reason = "r") Plain opensNothing;
              @GlassBoxFor(reason = "r", methods = "call") Mixed selectsOnlyPublicMembers;
              @GlassBoxFor(reason = "r", methods = "secret") Mixed method;
              @GlassBoxFor(reason = "r", fields = "hidden") Mixed field;
              @GlassBoxFor(reason = "r", types = "Nested") Mixed type;
              @GlassBoxFor(reason = "r", constructors = "\\\\(java\\\\.lang\\\\.String\\\\[\\\\]\\\\)") Mixed varargs;
              @GlassBoxFor(reason = "r", constructors = "\\\\(java\\\\.lang\\\\.String\\\\)") Mixed.Inner inner;
              @GlassBoxFor(reason = "r", constructors = "\\\\(\\\\)") Mixed publicConstructor;
              @GlassBoxFor(reason = "r", constructors = "\\\\(java\\\\.lang\\\\.String\\\\.\\\\.\\\\.\\\\)") Mixed varargsAsWritten;
              @GlassBoxFor(reason = "r", constructors = "\\\\(com\\\\.acme\\\\.sdk\\\\.Mixed, java\\\\.lang\\\\.String\\\\)") Mixed.Inner innerWithItsEnclosingInstance;
              @GlassBoxFor(reason = "r") Color enumConstructor;
              @GlassBoxFor(reason = "r", methods = "x") Point recordComponent;
              @GlassBoxFor(reason = REASON) Mixed notALiteral;
            }
            """,
            "com/acme/GrantedTest.java",
            """
            package com.acme;

            import com.acme.sdk.Mixed;
            import com.macstab.glassbox.api.GlassBoxFor;

            @GlassBoxFor(type = Mixed.class, reason = "r")
            class GrantedTest {
              @GlassBoxFor(reason = "r") Mixed mixed;
              Runnable anonymous = new Runnable() {
                public void run() { @GlassBoxFor(reason = "r") Mixed local = null; }
              };
            }
            """,
            "com/acme/OtherTest.java",
            """
            package com.acme;

            import com.acme.sdk.Mixed;
            import com.macstab.glassbox.api.GlassBoxFor;

            @GlassBoxFor(type = Mixed.class, reason = "r")
            class OtherTest {}
            """,
            "com/acme/NestedTest.java",
            """
            package com.acme;

            import com.acme.sdk.Mixed;
            import com.macstab.glassbox.api.GlassBoxFor;

            @GlassBoxFor(type = Mixed.class, types = "Nested", reason = "r")
            class NestedTest {}
            """,
            "com/acme/sdk/SamePackageTest.java",
            """
            package com.acme.sdk;

            import com.macstab.glassbox.api.GlassBoxFor;

            class SamePackageTest {
              @GlassBoxFor(reason = "r") Hidden hidden;
            }
            """);
    ElementInfo hidden =
        new ElementInfo(
            ElementKind.FIELD,
            "com.acme.sdk.Mixed",
            "hidden",
            "I",
            Visibility.PRIVATE,
            ElementKind.CLASS,
            Set.of());
    ElementInfo nested =
        new ElementInfo(
            ElementKind.CLASS,
            "com.acme.sdk.Mixed$Nested",
            "Nested",
            "",
            Visibility.PACKAGE,
            ElementKind.CLASS,
            Set.of(ElementInfo.Flag.STATIC));
    Path access =
        Files.writeString(
            dir.resolve("access.json"),
            OpenedElements.of(
                    List.of(
                        OpenedElement.glassBoxFor(
                            hidden,
                            Visibility.PUBLIC,
                            List.of(
                                new OpenedElement.Grant(
                                    "com.acme.GrantedTest", Set.of(), Set.of())),
                            Set.of()),
                        OpenedElement.glassBoxFor(
                            nested,
                            Visibility.PUBLIC,
                            List.of(
                                new OpenedElement.Grant("com.acme.NestedTest", Set.of(), Set.of())),
                            Set.of())))
                .toJson());

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir.resolve("net-test"),
            17,
            sources,
            List.of(library),
            true,
            "scope=test",
            "access=" + access.toUri());

    assertThat(result.glassBox())
        .as(result.findings().toString())
        .extracting(f -> f.message().substring(0, f.message().indexOf(':')))
        .containsExactlyInAnyOrder(
            "[GB0204] com.acme.CasesTest.inheritedTwoLevelsUp",
            "[GB0204] com.acme.CasesTest.method",
            "[GB0204] com.acme.CasesTest.field",
            "[GB0204] com.acme.CasesTest.type",
            "[GB0204] com.acme.CasesTest.varargs",
            "[GB0204] com.acme.CasesTest.inner",
            "[GB0205] com.acme.CasesTest.notALiteral",
            "[GB0204] com.acme.OtherTest",
            "[GB0204] com.acme.sdk.SamePackageTest.hidden");
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::message)
        .anySatisfy(message ->
            assertThat(message)
                .contains(
                    "nothing of com.acme.sdk.Grand.Inner is opened for com.acme.CasesTest: the build reads"
                        + " the declarations from the sources before they compile and resolved this name"
                        + " differently from javac; write the name fully qualified or import it by name"));
  }

  @Test
  void onlyATestCompilationComparesTheDeclarationsWithTheAccessFiles() throws IOException {
    Path library =
        PluginCompiler.compile(dir.resolve("net-library"), 17, SAFETY_NET_LIBRARY, false).classes();
    Map<String, String> sources =
        Map.of(
            "com/acme/UnscopedTest.java",
            """
            package com.acme;

            import com.acme.sdk.Mixed;
            import com.macstab.glassbox.api.GlassBoxFor;

            class UnscopedTest {
              @GlassBoxFor(reason = "r") Mixed mixed;
            }
            """);

    PluginCompiler.Result result =
        PluginCompiler.compile(dir.resolve("unscoped"), 17, sources, List.of(library), true);

    assertThat(result.glassBox()).isEmpty();
  }
}
