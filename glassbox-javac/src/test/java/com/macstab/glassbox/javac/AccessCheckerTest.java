/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.AccessKind;
import com.macstab.glassbox.rules.AccessRules;
import com.macstab.glassbox.rules.ElementInfo;
import com.macstab.glassbox.rules.ElementKind;
import com.macstab.glassbox.rules.OpenedElement;
import com.macstab.glassbox.rules.OpenedElements;
import com.macstab.glassbox.rules.PatternList;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.macstab.glassbox.rules.Visibility;

/**
 * Compiles test code against classes as they look after opening (public members) and checks the
 * accesses against the list of opened elements.
 */
class AccessCheckerTest {

  /** The library class after opening: everything public, originally private or package-private. */
  private static final String CLIENT =
      """
      package com.acme.sdk;

      public class Client {
        public int retries;
        public Client(String url) {}
        public void reset() {}
        public static class Session { public Session() {} }
        public class Call { public Call() {} }
      }
      """;

  private static final ElementInfo RETRIES = field("com.acme.sdk.Client", "retries", "I");
  private static final ElementInfo RESET =
      method("com.acme.sdk.Client", "reset", "()V", Visibility.PRIVATE);
  private static final ElementInfo CONSTRUCTOR =
      method("com.acme.sdk.Client", "<init>", "(Ljava/lang/String;)V", Visibility.PRIVATE);
  private static final ElementInfo SESSION =
      new ElementInfo(
          ElementKind.CLASS,
          "com.acme.sdk.Client$Session",
          "Session",
          "",
          Visibility.PRIVATE,
          ElementKind.CLASS,
          Set.of(ElementInfo.Flag.STATIC));
  private static final ElementInfo CALL_CONSTRUCTOR =
      method("com.acme.sdk.Client$Call", "<init>", "(Lcom/acme/sdk/Client;)V", Visibility.PRIVATE);

  @TempDir Path dir;

  @Test
  void declaringClassItsNestedClassesLambdasAndSubclassesMayAccess() throws IOException {
    OpenedElements opened = grantedTo("com.acme.ClientTest");
    Map<String, String> sources =
        sources(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class ClientTest {
              Client client = new Client("url");

              void direct() {
                client.reset();
                client.retries = client.retries + 1;
                Runnable lambda = () -> client.reset();
                Runnable reference = client::reset;
                Client.Session session = new Client.Session();
                Client.Call call = client.new Call();
              }

              class Nested {
                void nested() { client.retries++; }
              }

              static class Helper {
                void anonymous() {
                  new Object() {
                    void run() { new Client("x").reset(); }
                  };
                }
              }
            }
            """,
            "com/acme/SubClientTest.java",
            """
            package com.acme;

            class SubClientTest extends ClientTest {
              void inherited() { client.reset(); }
            }
            """);

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox()).isEmpty();
    assertThat(result.success()).as(result.findings().toString()).isTrue();
  }

  @Test
  void otherTestClassesNeedTheirOwnDeclaration() throws IOException {
    Map<String, String> sources =
        sources(
            "com/acme/OtherTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class OtherTest {
              void use(Client client) {
                client.reset();
                int value = client.retries;
                new Client("url");
              }
            }
            """);

    PluginCompiler.Result result =
        compile(sources, grantedTo("com.acme.ClientTest"), Policy.defaults());

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(tuple(7L, "[GB0201]"), tuple(8L, "[GB0201]"), tuple(9L, "[GB0201]"));
    assertThat(result.glassBox().get(0).message())
        .contains(
            "com.acme.sdk.Client.reset()",
            "is private",
            "com.acme.OtherTest has no @GlassBoxFor for com.acme.sdk.Client",
            "declared by com.acme.ClientTest");
  }

  @Test
  void projectRulesCanExcludeSubclassesOfTheDeclaringClass() throws IOException {
    Map<String, String> sources =
        sources(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class ClientTest {
              Client client;
              void direct() { client.reset(); }
            }
            """,
            "com/acme/LegacyClientTest.java",
            """
            package com.acme;

            class LegacyClientTest extends ClientTest {
              void inherited() { client.reset(); }
            }
            """);
    Policy policy =
        Policy.builder()
            .access(
                new AccessRules(
                    PatternList.EMPTY,
                    PatternList.EMPTY,
                    PatternList.EMPTY,
                    PatternList.of(List.of("Legacy.*"))))
            .build();

    PluginCompiler.Result result = compile(sources, grantedTo("com.acme.ClientTest"), policy);

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                4L,
                "[GB0202] com.acme.sdk.Client.reset(): test class com.acme.LegacyClientTest is not"
                    + " allowed by the project's GlassBox access rules"));
  }

  @Test
  void declarationsRestrictAccessKinds() throws IOException {
    OpenedElements opened =
        OpenedElements.of(
            List.of(
                OpenedElement.glassBoxFor(
                    RETRIES,
                    Visibility.PUBLIC,
                    List.of(
                        new OpenedElement.Grant(
                            "com.acme.ClientTest", Set.of(AccessKind.READ), Set.of())),
                    Set.of())));
    Map<String, String> sources =
        sources(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class ClientTest {
              void use(Client client) {
                int value = client.retries;
                client.retries = 3;
                client.retries += 1;
              }
            }
            """);

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, PluginCompiler.Finding::message)
        .containsExactly(
            tuple(
                8L,
                "[GB0206] com.acme.sdk.Client.retries: write access is not allowed by the"
                    + " @GlassBoxFor of com.acme.ClientTest"),
            tuple(
                9L,
                "[GB0206] com.acme.sdk.Client.retries: write access is not allowed by the"
                    + " @GlassBoxFor of com.acme.ClientTest"));
  }

  @Test
  void glassBoxElementsFollowTheirOwnAndTheProjectRules() throws IOException {
    ElementInfo state = field("com.acme.Calc", "state", "I");
    OpenedElements opened =
        OpenedElements.of(
            List.of(
                new OpenedElement(
                    state,
                    Visibility.PUBLIC,
                    OpenedElement.Origin.GLASSBOX,
                    new AccessRules(
                        PatternList.EMPTY,
                        PatternList.of(List.of("{class}Test")),
                        PatternList.EMPTY,
                        PatternList.EMPTY),
                    Set.of(AccessKind.READ),
                    Set.of(),
                    List.of(),
                    Set.of())));
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/Calc.java",
        """
        package com.acme;

        public class Calc { public int state; }
        """);
    sources.put(
        "com/acme/other/CalcTest.java",
        """
        package com.acme.other;

        class CalcTest {
          int read(com.acme.Calc calc) { return calc.state; }
          void write(com.acme.Calc calc) { calc.state = 1; }
        }
        """);
    sources.put(
        "com/acme/other/PricingTest.java",
        """
        package com.acme.other;

        class PricingTest {
          int read(com.acme.Calc calc) { return calc.state; }
        }
        """);

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactlyInAnyOrder(tuple(5L, "[GB0206]"), tuple(4L, "[GB0202]"));
  }

  @Test
  void accessesThatTheOriginalVisibilityAllowsAreNotChecked() throws IOException {
    ElementInfo state =
        new ElementInfo(
            ElementKind.FIELD,
            "com.acme.Calc",
            "state",
            "I",
            Visibility.PACKAGE,
            ElementKind.CLASS,
            Set.of());
    OpenedElements opened =
        OpenedElements.of(
            List.of(OpenedElement.glassBoxFor(state, Visibility.PUBLIC, List.of(), Set.of())));
    Map<String, String> sources = new HashMap<>();
    sources.put("com/acme/Calc.java", "package com.acme; public class Calc { public int state; }");
    sources.put(
        "com/acme/CalcTest.java",
        "package com.acme; class CalcTest { int read(Calc c) { return c.state; } }");

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox()).isEmpty();
  }

  @Test
  void aProtectedMemberIsOnlyAccessibleThroughTheSubclassOrItsSubclassesAsQualifier()
      throws IOException {
    OpenedElements opened = protectedBase();
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/base/Base.java",
        """
        package com.acme.base;

        public class Base {
          public int state;
          public void run() {}
          public Base() {}
        }
        """);
    sources.put(
        "com/acme/SubTest.java",
        """
        package com.acme;

        import com.acme.base.Base;

        class SubTest extends Base {
          int viaThis() { run(); return this.state + super.state; }
          int viaSubclass(SubTest other) { other.run(); return other.state; }
          int viaBase(Base other) { other.run(); return other.state; }
        }
        """);

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactlyInAnyOrder(tuple(8L, "[GB0202]"), tuple(8L, "[GB0202]"));
  }

  @Test
  void aProtectedConstructorOfAnotherPackageIsOnlyAccessibleThroughSuperOrAnAnonymousClass()
      throws IOException {
    OpenedElements opened = protectedBase();
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/base/Base.java",
        """
        package com.acme.base;

        public class Base {
          public Base(int unused) {}
          public Base() {}
        }
        """);
    sources.put(
        "com/acme/SubTest.java",
        """
        package com.acme;

        import com.acme.base.Base;

        class SubTest extends Base {
          SubTest() { super(1); }
          Base anonymous() { return new Base() {}; }
          Base plain() { return new Base(); }
        }
        """);

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(tuple(8L, "[GB0202]"));
  }

  @Test
  void staticMembersNestedTypesAndMethodReferencesFollowTheProtectedAccessRules()
      throws IOException {
    OpenedElements opened = protectedBase();
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/base/Base.java",
        """
        package com.acme.base;

        public class Base {
          public static int count;
          public int state;
          public void run() {}
          public Base() {}
          public static class Helper {}
        }
        """);
    sources.put(
        "com/acme/SubTest.java",
        """
        package com.acme;

        import com.acme.base.Base;

        class SubTest extends Base {
          int viaStatic() { return Base.count; }
          Base.Helper viaNestedType() { return null; }
          Runnable viaOwnReference() { return this::run; }
          Runnable viaBaseReference(Base other) { return other::run; }
          int viaNewSubclass() { return new SubTest().state; }
          int viaCast() { return ((Base) this).state; }
          SubTest peer;
          int viaSubclassField() { return this.peer.state; }
        }
        """);

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(tuple(9L, "[GB0202]"), tuple(11L, "[GB0202]"));
  }

  @Test
  void aQualifiedSuperOfAnEnclosingSubclassAndAQualifiedSuperConstructorCallAreAllowed()
      throws IOException {
    OpenedElements opened = protectedBase();
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/base/Base.java",
        """
        package com.acme.base;

        public class Base {
          public int state;
          public void run() {}
          public Base() {}
          public class Member {
            protected Member() {}
          }
        }
        """);
    sources.put(
        "com/acme/SubTest.java",
        """
        package com.acme;

        import com.acme.base.Base;

        class SubTest extends Base {
          class Inner {
            void viaQualifiedSuper() { SubTest.super.run(); }
          }
        }
        """);
    sources.put(
        "com/acme/MemberTest.java",
        """
        package com.acme;

        import com.acme.base.Base;

        class MemberTest extends Base.Member {
          MemberTest(Base outer) { outer.super(); }        }
        """);

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.success()).as(result.findings().toString()).isTrue();
    assertThat(result.glassBox()).isEmpty();
  }

  @Test
  void quarkusTestClassesCannotSeeOpenedMembersEvenWhenDeclared() throws IOException {
    Map<String, String> sources =
        sources(
            "io/quarkus/test/junit/QuarkusTest.java",
            "package io.quarkus.test.junit; public @interface QuarkusTest {}",
            "io/quarkus/test/junit/QuarkusIntegrationTest.java",
            "package io.quarkus.test.junit; public @interface QuarkusIntegrationTest {}",
            "io/quarkus/test/junit/main/QuarkusMainTest.java",
            "package io.quarkus.test.junit.main; public @interface QuarkusMainTest {}",
            "com/acme/AppTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;
            import io.quarkus.test.junit.QuarkusTest;

            @QuarkusTest
            class AppTest {
              Client client;
              void direct() { client.reset(); }
              void lambda() { Runnable r = () -> client.retries++; }
              void anonymous() { new Object() { void run() { client.reset(); } }; }
              class Nested { void nested() { client.reset(); } }
              void plain() { String s = "no opened member"; }
            }
            """,
            "com/acme/AppIT.java",
            """
            package com.acme;

            import com.acme.sdk.Client;
            import io.quarkus.test.junit.QuarkusIntegrationTest;

            @QuarkusIntegrationTest
            class AppIT {
              void direct(Client client) { client.reset(); }
            }
            """,
            "com/acme/AppMainTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;
            import io.quarkus.test.junit.main.QuarkusMainTest;

            @QuarkusMainTest
            class AppMainTest {
              void direct(Client client) { client.reset(); }
            }
            """);
    OpenedElements opened = grantedTo("com.acme.AppTest");

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactlyInAnyOrder(
            tuple(9L, "[GB0213]"),
            tuple(10L, "[GB0213]"),
            tuple(11L, "[GB0213]"),
            tuple(12L, "[GB0213]"),
            tuple(8L, "[GB0213]"),
            tuple(8L, "[GB0213]"));
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::message)
        .anyMatch(m -> m.contains("@QuarkusTest loads the application classes itself"))
        .anyMatch(m -> m.contains("@QuarkusIntegrationTest loads the application classes itself"))
        .anyMatch(m -> m.contains("@QuarkusMainTest loads the application classes itself"))
        .allMatch(m -> m.contains("cannot see opened members in GlassBox 2.0.0"))
        .allMatch(m -> m.contains("plain JUnit test"));
  }

  @Test
  void quarkusComponentTestClassesCannotSeeOpenedMembers() throws IOException {
    Map<String, String> sources =
        sources(
            "io/quarkus/test/component/QuarkusComponentTest.java",
            "package io.quarkus.test.component; public @interface QuarkusComponentTest {}",
            "com/acme/AppComponentTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;
            import io.quarkus.test.component.QuarkusComponentTest;

            @QuarkusComponentTest
            class AppComponentTest {
              void direct(Client client) { client.reset(); }
            }
            """);
    OpenedElements opened = grantedTo("com.acme.AppComponentTest");

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .singleElement()
        .satisfies(f -> {
          assertThat(f.message()).startsWith("[GB0213]");
          assertThat(f.message())
              .contains("@QuarkusComponentTest loads the application classes itself");
        });
  }

  @Test
  void subclassesAndMetaAnnotatedClassesOfQuarkusTestsAreQuarkusTestsToo() throws IOException {
    Map<String, String> sources =
        sources(
            "io/quarkus/test/junit/QuarkusTest.java",
            "package io.quarkus.test.junit; public @interface QuarkusTest {}",
            "com/acme/Custom.java",
            "package com.acme; @io.quarkus.test.junit.QuarkusTest public @interface Custom {}",
            "com/acme/TwoLevel.java",
            "package com.acme; @Custom public @interface TwoLevel {}",
            "com/acme/Cyclic.java",
            "package com.acme; @CyclicBack public @interface Cyclic {}",
            "com/acme/CyclicBack.java",
            "package com.acme; @Cyclic public @interface CyclicBack {}",
            "com/acme/BaseTest.java",
            """
            package com.acme;

            @io.quarkus.test.junit.QuarkusTest
            class BaseTest {}
            """,
            "com/acme/SubTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class SubTest extends BaseTest {
              void direct(Client client) { client.reset(); }
              class Nested { void nested(Client client) { client.reset(); } }
            }
            """,
            "com/acme/CustomTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            @TwoLevel
            class CustomTest {
              void direct(Client client) { client.reset(); }
            }
            """,
            "com/acme/CyclicTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            @Cyclic
            class CyclicTest {
              void direct(Client client) { client.reset(); }
            }
            """);
    OpenedElements opened = grantedTo("com.acme.SubTest");

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactlyInAnyOrder(
            tuple(6L, "[GB0213]"),
            tuple(7L, "[GB0213]"),
            tuple(7L, "[GB0213]"),
            // The meta-annotation cycle without @QuarkusTest ends; it is a plain, undeclared test.
            tuple(7L, "[GB0201]"));
    assertThat(result.glassBox())
        .filteredOn(f -> f.message().contains("@QuarkusTest loads"))
        .hasSize(3);
  }

  @Test
  void aSimilarlyNamedAnnotationAndPlainTestsAreNotAffected() throws IOException {
    Map<String, String> sources =
        sources(
            "com/acme/QuarkusTest.java",
            "package com.acme; public @interface QuarkusTest {}",
            "com/acme/AppTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            @QuarkusTest
            class AppTest {
              void direct(Client client) { client.reset(); }
            }
            """);

    PluginCompiler.Result result =
        compile(sources, grantedTo("com.acme.AppTest"), Policy.defaults());

    assertThat(result.glassBox()).isEmpty();
    assertThat(result.success()).as(result.findings().toString()).isTrue();
  }

  /** Everything of {@code Base} was protected and is public after opening, allowed for BaseTest. */
  private OpenedElements protectedBase() {
    AccessRules rules =
        new AccessRules(
            PatternList.EMPTY,
            PatternList.of(List.of("{class}Test")),
            PatternList.EMPTY,
            PatternList.EMPTY);
    List<OpenedElement> elements = new java.util.ArrayList<>();
    for (ElementInfo info :
        List.of(
            new ElementInfo(
                ElementKind.FIELD,
                "com.acme.base.Base",
                "state",
                "I",
                Visibility.PROTECTED,
                ElementKind.CLASS,
                Set.of()),
            method("com.acme.base.Base", "run", "()V", Visibility.PROTECTED),
            method("com.acme.base.Base", "<init>", "()V", Visibility.PROTECTED),
            method("com.acme.base.Base", "<init>", "(I)V", Visibility.PROTECTED),
            method("com.acme.base.Base$Member", "<init>", "()V", Visibility.PROTECTED),
            new ElementInfo(
                ElementKind.FIELD,
                "com.acme.base.Base",
                "count",
                "I",
                Visibility.PROTECTED,
                ElementKind.CLASS,
                Set.of(ElementInfo.Flag.STATIC)),
            new ElementInfo(
                ElementKind.CLASS,
                "com.acme.base.Base$Helper",
                "Helper",
                "",
                Visibility.PROTECTED,
                ElementKind.CLASS,
                Set.of(ElementInfo.Flag.STATIC)))) {
      elements.add(
          new OpenedElement(
              info,
              Visibility.PUBLIC,
              OpenedElement.Origin.GLASSBOX,
              rules,
              Set.of(),
              Set.of(),
              List.of(),
              Set.of()));
    }
    return OpenedElements.of(elements);
  }

  @Test
  void extendingOrCreatingAGenericOpenedTypeIsAnExtendOrNewAccess() throws IOException {
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/sdk/Client.java",
        """
        package com.acme.sdk;

        public class Client {
          public static class Handler<T> { public Handler() {} }
        }
        """);
    sources.put(
        "com/acme/ClientTest.java",
        """
        package com.acme;

        import com.acme.sdk.Client;

        class ClientTest extends Client.Handler<String> {
          Object created = new Client.Handler<String>();
          Object diamond = new Client.Handler<>();
          Object annotated = new Client.@Marker Handler<String>();

          static class Annotated extends Client.@Marker Handler<String> {}
        }
        """);
    sources.put(
        "com/acme/Marker.java",
        """
        package com.acme;

        import java.lang.annotation.ElementType;
        import java.lang.annotation.Target;

        @Target(ElementType.TYPE_USE)
        @interface Marker {}
        """);
    ElementInfo handler =
        new ElementInfo(
            ElementKind.CLASS,
            "com.acme.sdk.Client$Handler",
            "Handler",
            "",
            Visibility.PRIVATE,
            ElementKind.CLASS,
            Set.of(ElementInfo.Flag.STATIC));
    OpenedElements opened =
        OpenedElements.of(
            List.of(
                OpenedElement.glassBoxFor(
                    handler,
                    Visibility.PUBLIC,
                    List.of(
                        new OpenedElement.Grant(
                            "com.acme.ClientTest",
                            Set.of(AccessKind.EXTEND, AccessKind.NEW),
                            Set.of())),
                    Set.of())));

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox()).isEmpty();
  }

  @Test
  void aParenthesizedFieldIsWrittenAsWell() throws IOException {
    OpenedElements opened =
        OpenedElements.of(
            List.of(
                OpenedElement.glassBoxFor(
                    RETRIES,
                    Visibility.PUBLIC,
                    List.of(
                        new OpenedElement.Grant(
                            "com.acme.ClientTest", Set.of(AccessKind.READ), Set.of())),
                    Set.of())));
    Map<String, String> sources =
        sources(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class ClientTest {
              void use(Client client) {
                (client.retries) = 3;
                (client.retries)++;
              }
            }
            """);

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(tuple(7L, "[GB0206]"), tuple(8L, "[GB0206]"));
  }

  @Test
  void theMissingDeclarationIsNamedForAClassThatCanCarryIt() throws IOException {
    Map<String, String> sources =
        sources(
            "com/acme/OtherTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class OtherTest {
              Object anonymous = new Object() { void run(Client client) { client.reset(); } };
              void local() {
                class Helper { void run(Client client) { client.reset(); } }
              }
            }
            """);

    PluginCompiler.Result result =
        compile(sources, grantedTo("com.acme.ClientTest"), Policy.defaults());

    // An anonymous or local class cannot carry @GlassBoxFor; OtherTest can.
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::message)
        .allSatisfy(
            message -> assertThat(message).contains("com.acme.OtherTest has no @GlassBoxFor"))
        .hasSize(2);
  }

  @Test
  void withoutAccessFilesNothingIsChecked() {
    Map<String, String> sources =
        sources(
            "com/acme/OtherTest.java",
            """
            package com.acme;

            class OtherTest {
              void use(com.acme.sdk.Client client) { client.reset(); }
            }
            """);

    PluginCompiler.Result result =
        PluginCompiler.compile(
            dir, 17, sources, true, "access=" + dir.resolve("missing.json").toUri());

    assertThat(result.success()).as(result.findings().toString()).isTrue();
    assertThat(result.glassBox()).isEmpty();
  }

  @Test
  void aFindingNamesAnInnerClassConstructorByItsSourceParameters() throws IOException {
    Map<String, String> sources =
        sources(
            "com/acme/OtherTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class OtherTest {
              void use(Client client) { client.new Call(); }
            }
            """);

    PluginCompiler.Result result =
        compile(sources, grantedTo("com.acme.ClientTest"), Policy.defaults());

    // The access file holds the class-file descriptor, with the enclosing instance; the finding
    // names the constructor as a constructor pattern does.
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::message)
        .containsExactly(
            "[GB0201] com.acme.sdk.Client.Call(): is private; com.acme.OtherTest has no"
                + " @GlassBoxFor for com.acme.sdk.Client.Call (declared by com.acme.ClientTest)");
  }

  private OpenedElements grantedTo(String testClass) {
    List<OpenedElement.Grant> grants =
        List.of(new OpenedElement.Grant(testClass, Set.of(), Set.of()));
    return OpenedElements.of(
        List.of(
            OpenedElement.glassBoxFor(RETRIES, Visibility.PUBLIC, grants, Set.of()),
            OpenedElement.glassBoxFor(RESET, Visibility.PUBLIC, grants, Set.of()),
            OpenedElement.glassBoxFor(CONSTRUCTOR, Visibility.PUBLIC, grants, Set.of()),
            OpenedElement.glassBoxFor(SESSION, Visibility.PUBLIC, grants, Set.of()),
            OpenedElement.glassBoxFor(CALL_CONSTRUCTOR, Visibility.PUBLIC, grants, Set.of())));
  }

  private PluginCompiler.Result compile(
      Map<String, String> sources, OpenedElements opened, Policy policy) throws IOException {
    Path access = Files.writeString(dir.resolve("access.json"), opened.toJson());
    Path policyFile = Files.writeString(dir.resolve("policy.json"), PolicyJson.write(policy));
    return PluginCompiler.compile(
        dir.resolve("out"),
        17,
        sources,
        true,
        "policy=" + policyFile.toUri(),
        "access=" + access.toUri());
  }

  private static Map<String, String> sources(String... pathsAndSources) {
    Map<String, String> sources = new HashMap<>();
    sources.put("com/acme/sdk/Client.java", CLIENT);
    for (int i = 0; i < pathsAndSources.length; i += 2) {
      sources.put(pathsAndSources[i], pathsAndSources[i + 1]);
    }
    return sources;
  }

  private static ElementInfo field(String owner, String name, String descriptor) {
    return new ElementInfo(
        ElementKind.FIELD,
        owner,
        name,
        descriptor,
        Visibility.PRIVATE,
        ElementKind.CLASS,
        Set.of());
  }

  private static ElementInfo method(
      String owner, String name, String descriptor, Visibility visibility) {
    ElementKind kind = "<init>".equals(name) ? ElementKind.CONSTRUCTOR : ElementKind.METHOD;
    return new ElementInfo(kind, owner, name, descriptor, visibility, ElementKind.CLASS, Set.of());
  }

  @Test
  void anOpenedTypeIsCheckedAlsoWhereItsNameIsNotWritten() throws IOException {
    Map<String, String> sources = new HashMap<>();
    sources.put(
        "com/acme/sdk/Client.java",
        """
        package com.acme.sdk;

        public class Client {
          public Session session() { return new Session(); }
          public static class Session {
            public static Session create() { return new Session(); }
            public void close() {}
          }
        }
        """);
    sources.put(
        "com/acme/OtherTest.java",
        """
        package com.acme;

        import static com.acme.sdk.Client.Session.create;

        import com.acme.sdk.Client;

        class OtherTest {
          void viaStaticImport() { create(); }
          void viaExpression(Client client) { client.session().close(); }
        }
        """);
    OpenedElements opened =
        OpenedElements.of(
            List.of(
                OpenedElement.glassBoxFor(
                    SESSION,
                    Visibility.PUBLIC,
                    List.of(new OpenedElement.Grant("com.acme.ClientTest", Set.of(), Set.of())),
                    Set.of())));

    PluginCompiler.Result result = compile(sources, opened, Policy.defaults());

    // Without the opening javac rejects both lines: Session is private in Client.
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(tuple(8L, "[GB0201]"), tuple(9L, "[GB0201]"));
  }

  private static final String SESSIONS =
      """
      package com.acme.sdk;

      public class Client {
        public Session session() { return new Session(); }
        public Session[] sessions() { return new Session[0]; }
        public static PublicSession publicSession() { return new PublicSession(); }
        public static class Session {
          public static int count;
          public int id;
          public static Session create() { return new Session(); }
          public void close() {}
        }
        public static class PublicSession extends Session {}
      }
      """;

  @Test
  void anOpenedTypeIsCheckedAsTheTypeAMemberIsSelectedFrom() throws IOException {
    Map<String, String> sources =
        Map.of(
            "com/acme/sdk/Client.java",
            SESSIONS,
            "com/acme/OtherTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;
            import static java.util.Objects.*;
            import static com.acme.sdk.Client.Session.*;

            class OtherTest {
              void use(Client client) {
                create();
                count++;
                Runnable reference = client.session()::close;
                int id = client.sessions()[0].id;
                int length = client.sessions().length;
                client.session().toString();
              }
            }
            """);

    PluginCompiler.Result result = compile(sources, sessionGrantedTo(), Policy.defaults());

    // Without the opening javac rejects every line: Session is private in Client.
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(
            tuple(9L, "[GB0201]"),
            tuple(10L, "[GB0201]"),
            tuple(11L, "[GB0201]"),
            tuple(12L, "[GB0201]"),
            tuple(13L, "[GB0201]"),
            tuple(14L, "[GB0201]"));
  }

  @Test
  void aMemberSelectedFromATypeThatWasAccessibleIsNotCheckedAsTheOpenedType() throws IOException {
    Map<String, String> sources =
        Map.of(
            "com/acme/sdk/Client.java",
            SESSIONS,
            "com/acme/OtherTest.java",
            """
            package com.acme;

            import static java.util.Objects.requireNonNull;
            import static com.acme.sdk.Client.PublicSession.create;

            import com.acme.sdk.Client;

            class OtherTest {
              static int own;
              int counter;

              <T extends Comparable<T>> void use(Client client, T value) {
                Client.publicSession().close();
                create();
                int count = Client.PublicSession.count;
                Runnable reference = Client.publicSession()::close;
                Object session = requireNonNull(client.session());
                value.compareTo(value);
                this.counter = own++;
                super.toString();
              }
            }
            """);

    PluginCompiler.Result result = compile(sources, sessionGrantedTo(), Policy.defaults());

    // All of it compiles without the opening: the public subclass is the qualifying type.
    assertThat(result.glassBox()).isEmpty();
    assertThat(result.success()).as(result.findings().toString()).isTrue();
  }

  @Test
  void theDeclaringClassUsesTheOpenedTypeThroughExpressionsAsAReference() throws IOException {
    Map<String, String> sources =
        Map.of(
            "com/acme/sdk/Client.java",
            SESSIONS,
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;

            class ClientTest {
              void use(Client client) {
                client.session().close();
              }
            }
            """);
    OpenedElements referenceOnly = sessionGrantedTo(AccessKind.REFERENCE);
    OpenedElements newOnly = sessionGrantedTo(AccessKind.NEW);

    assertThat(compile(sources, referenceOnly, Policy.defaults()).glassBox()).isEmpty();
    assertThat(compile(sources, newOnly, Policy.defaults()).glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(tuple(7L, "[GB0206]"));
  }

  @Test
  void aStaticImportJavacCannotResolveIsPassedOver() throws IOException {
    Map<String, String> sources =
        Map.of(
            "com/acme/sdk/Client.java",
            SESSIONS,
            "com/acme/OtherTest.java",
            """
            package com.acme;

            import static com.acme.Missing.*;
            import static com.acme.sdk.Client.Session.create;

            class OtherTest {
              void use() { create(); }
            }
            """);

    PluginCompiler.Result result = compile(sources, sessionGrantedTo(), Policy.defaults());

    assertThat(result.success()).isFalse();
    assertThat(result.glassBox())
        .extracting(PluginCompiler.Finding::line, f -> f.message().substring(0, 8))
        .containsExactly(tuple(7L, "[GB0201]"));
  }

  private static OpenedElements sessionGrantedTo(AccessKind... kinds) {
    return OpenedElements.of(
        List.of(
            OpenedElement.glassBoxFor(
                SESSION,
                Visibility.PUBLIC,
                List.of(new OpenedElement.Grant("com.acme.ClientTest", Set.of(kinds), Set.of())),
                Set.of())));
  }
}
