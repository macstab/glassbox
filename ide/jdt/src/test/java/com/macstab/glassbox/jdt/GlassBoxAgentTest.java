/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;

/**
 * Runs the Eclipse batch compiler, the compiler of Eclipse and of the JDT language server, with and
 * without the agent.
 */
class GlassBoxAgentTest {

  private static final Pattern ERROR = Pattern.compile("ERROR in (\\S+) \\(at line (\\d+)\\)");

  @TempDir Path dir;

  /** The compiler's output of the last compile. */
  private String output = "";

  /** Further {@code -javaagent} jars, placed after the GlassBox agent of a compile with it. */
  private final List<Path> furtherAgents = new ArrayList<>();

  @BeforeEach
  void needsAModernJdk() {
    // ECJ 3.46 runs on Java 21 and newer.
    assumeTrue(Runtime.version().feature() >= 21);
  }

  @Test
  void testCodeSeesGlassBoxElementsAndMainCodeDoesNot() throws Exception {
    write(
        "src/main/java/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
          @GlassBox(visibility = GlassBox.PACKAGE) private int nearby;
          @GlassBox(testClasses = "{class}Test") private int own;
          private int hidden;
          @GlassBox private int step() { return 1; }
        }
        """);
    write(
        "src/main/java/com/acme/Main.java",
        """
        package com.acme;
        class Main {
          int use(Calc calc) { return calc.state; }
        }
        """);
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) {
            calc.state = 1;
            return calc.step() + calc.own + calc.nearby + calc.hidden;
          }
        }
        """);
    write(
        "src/test/java/com/acme/other/PricingTest.java",
        """
        package com.acme.other;
        class PricingTest {
          int use(com.acme.Calc calc) { return calc.own; }
        }
        """);

    List<String> without = compile(false, List.of());
    List<String> with = compile(true, List.of());

    assertThat(without)
        .contains("Main.java:3", "CalcTest.java:4", "CalcTest.java:5", "PricingTest.java:3");
    assertThat(with)
        .containsExactlyInAnyOrder(
            "Main.java:3", "CalcTest.java:5", "CalcTest.java:5", "PricingTest.java:3");
  }

  @Test
  void thePolicysTestSourceRootsOverrideTheDefaultLayout() throws Exception {
    // Without a policy, src/testFixtures/java is test code (any source set but main is); the
    // build names its test roots, so a policy that only lists src/test/java makes it main code.
    write(
        "src/main/java/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
        }
        """);
    write(
        "src/testFixtures/java/com/acme/other/CalcProbe.java",
        """
        package com.acme.other;
        class CalcProbe {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);
    // The configured root, for comparison: GlassBox still opens the field for it.
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);
    Path policyDir = Files.createDirectories(dir.resolve("build/glassbox"));
    // ECJ reports a compilation unit's path resolved of symlinks (e.g. /private/var on macOS);
    // the configured root must match that, like a build's absolute path would.
    Policy policy =
        Policy.builder()
            .testSourceRoots(List.of(dir.resolve("src/test/java").toRealPath().toString()))
            .build();
    Files.writeString(policyDir.resolve("policy.json"), PolicyJson.write(policy));

    List<String> with = compile(true, List.of());

    assertThat(with).containsExactly("CalcProbe.java:3");
  }

  @Test
  void woventMethodsFallBackToTheCompilersOwnAnswerWhenTheHooksAreNotPublished() throws Exception {
    write(
        "src/main/java/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
        }
        """);
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """);

    List<String> without = compile(false, List.of());
    Path out = Files.createDirectories(dir.resolve("skip-hooks"));
    List<String> withoutHooksPublished =
        compileSources(true, true, List.of(dir.resolve("src")), out, List.of());

    // The agent is woven in, but the hooks are missing: every decision falls back to the
    // compiler's own answer, with no crash, so the result is the same as without the agent.
    assertThat(withoutHooksPublished).isEqualTo(without);
  }

  @Test
  void openedNestedTypeIsVisibleThroughItsEnclosingType() throws Exception {
    write(
        "src/main/java/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox(constructors = true)
          private static final class Key { Key(String name) {} }
          private static final class Hidden {}
        }
        """);
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          Object key() { return new com.acme.Calc.Key("CHF"); }
          Object hidden() { return new com.acme.Calc.Hidden(); }
        }
        """);

    // The compiler checks a member type reached through its enclosing type with
    // canBeSeenBy(receiverType, invocationType), not with the scope of the access.
    assertThat(compile(false, List.of())).contains("CalcTest.java:3");
    assertThat(compile(true, List.of())).containsExactly("CalcTest.java:4");
  }

  @Test
  void glassBoxForOpensLibraryClassesForTheDeclaringClassAndItsSubclasses() throws Exception {
    Path library = dir.resolve("library");
    Files.createDirectories(library);
    write(
        "lib/com/acme/sdk/Client.java",
        """
        package com.acme.sdk;
        public class Client {
          private int retries;
          private String url;
          private void reset() {}
        }
        """);
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of())).isEmpty();
    write(
        "src/test/java/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(methods = "reset", fields = "retries") Client client;
          void use() {
            client.reset();
            client.retries++;
            Runnable r = () -> client.reset();
            String u = client.url;
          }
          class Nested { void nested() { client.reset(); } }
        }
        """);
    write(
        "src/test/java/com/acme/RetryClientTest.java",
        """
        package com.acme;
        class RetryClientTest extends ClientTest {
          void inherited() { client.reset(); }
        }
        """);
    write(
        "src/test/java/com/acme/OtherTest.java",
        """
        package com.acme;
        class OtherTest {
          void sneak(com.acme.sdk.Client client) { client.reset(); }
        }
        """);

    List<String> without = compile(false, List.of(library));
    List<String> with = compile(true, List.of(library));

    assertThat(without).hasSizeGreaterThanOrEqualTo(6);
    assertThat(with).containsExactlyInAnyOrder("ClientTest.java:10", "OtherTest.java:3");
  }

  @Test
  void inheritedOpensTheSuperclassesInTheLibraryOfTheDeclaredTypeOnly() throws Exception {
    // The build opens the declared type and its superclasses in the same library; a class that is
    // not one of them, or a superclass in another library, stays closed.
    Path library = dir.resolve("library");
    Path parentLibrary = dir.resolve("parent-library");
    Files.createDirectories(library);
    Files.createDirectories(parentLibrary);
    write(
        "parent/com/acme/parent/Parent.java",
        "package com.acme.parent; public class Parent { protected int hidden; }\n");
    assertThat(compileSources(false, List.of(dir.resolve("parent")), parentLibrary, List.of()))
        .isEmpty();
    write(
        "lib/com/acme/sdk/Base.java",
        "package com.acme.sdk; public class Base { protected void reset() {} protected int secret; }\n");
    write(
        "lib/com/acme/sdk/Client.java",
        "package com.acme.sdk; public class Client extends Base { private int retries; }\n");
    write(
        "lib/com/acme/sdk/Child.java",
        """
        package com.acme.sdk;
        public class Child extends com.acme.parent.Parent { private int own; }
        """);
    write(
        "lib/com/acme/sdk/Holder.java",
        "package com.acme.sdk; public class Holder { public static class Inner extends Base {} }\n");
    write(
        "lib/com/acme/sdk/Other.java",
        "package com.acme.sdk; public class Other { protected void reset() {} protected int secret; }\n");
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of(parentLibrary)))
        .isEmpty();
    write(
        "src/test/java/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.acme.sdk.Other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = Client.class, inherited = true)
        class ClientTest {
          void use(Client client, Other other) {
            client.reset();
            int a = client.secret + client.retries;
            other.reset();
            int b = other.secret;
          }
        }
        """);
    write(
        "src/test/java/com/acme/NamedTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.acme.sdk.Other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Client", inherited = true)
        class NamedTest {
          void use(Client client, Other other) {
            client.reset();
            other.reset();
          }
        }
        """);
    write(
        "src/test/java/com/acme/FieldTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.acme.sdk.Other;
        import com.macstab.glassbox.api.GlassBoxFor;
        class FieldTest {
          @GlassBoxFor(inherited = true) Client declared;
          void use(Client client, Other other) {
            client.reset();
            other.reset();
          }
        }
        """);
    write(
        "src/test/java/com/acme/NestedTest.java",
        """
        package com.acme;
        import com.acme.sdk.Holder;
        import com.acme.sdk.Other;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Holder$Inner", inherited = true)
        class NestedTest {
          void use(Holder.Inner inner, Other other) {
            inner.reset();
            other.reset();
          }
        }
        """);
    write(
        "src/test/java/com/acme/MissingTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Missing", inherited = true)
        @GlassBoxFor(typeName = "com.acme.sdk.Missing$Inner", inherited = true)
        @GlassBoxFor(typeName = "com.acme.sdk.Holder$Missing", inherited = true)
        class MissingTest {
          void use(Client client) { client.reset(); }
        }
        """);
    write(
        "src/test/java/com/acme/ChildTest.java",
        """
        package com.acme;
        import com.acme.sdk.Child;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = Child.class, inherited = true)
        class ChildTest {
          int use(Child child) { return child.own + child.hidden; }
        }
        """);

    List<String> without = compile(false, List.of(library, parentLibrary));
    List<String> with = compile(true, List.of(library, parentLibrary));

    assertThat(without).hasSizeGreaterThanOrEqualTo(11);
    assertThat(with)
        .containsExactlyInAnyOrder(
            "ClientTest.java:10",
            "ClientTest.java:11",
            "NamedTest.java:9",
            "FieldTest.java:9",
            "NestedTest.java:9",
            "MissingTest.java:8",
            "ChildTest.java:6");
  }

  @Test
  void aTypeNestedInAnOpenedTypeIsOpenedAsTheBuildDoesAndNoDeeper() throws Exception {
    // @GlassBox(all = true) and types = true open the direct nested types of the class, and only
    // for the tests of its own module.
    write("checkout/build.gradle.kts", "");
    write(
        "checkout/src/main/java/com/acme/AllOuter.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(all = true)
        public class AllOuter {
          private static class Hidden { private static class Deep {} }
        }
        """);
    write(
        "checkout/src/main/java/com/acme/TypesOuter.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(types = true)
        public class TypesOuter {
          private static class Hidden {}
        }
        """);
    write(
        "checkout/src/main/java/com/acme/FieldsOuter.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(fields = true)
        public class FieldsOuter {
          private static class Hidden {}
        }
        """);
    write(
        "checkout/src/main/java/com/acme/PackageOnly.java",
        "package com.acme; class PackageOnly {}\n");
    write(
        "pricing/com/acme/Foreign.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(all = true)
        public class Foreign { private static class Hidden {} }
        """);
    Path main = Files.createDirectories(dir.resolve("checkout/build/classes/java/main"));
    Path pricing = Files.createDirectories(dir.resolve("pricing-out"));
    assertThat(compileSources(false, List.of(dir.resolve("checkout/src/main")), main, List.of()))
        .isEmpty();
    assertThat(compileSources(false, List.of(dir.resolve("pricing")), pricing, List.of()))
        .isEmpty();
    write(
        "checkout/src/test/java/com/acme/other/OuterTest.java",
        """
        package com.acme.other;
        import com.acme.AllOuter;
        import com.acme.FieldsOuter;
        import com.acme.Foreign;
        import com.acme.TypesOuter;
        class OuterTest {
          void use() {
            AllOuter.Hidden all = null;
            AllOuter.Hidden.Deep deep = null;
            TypesOuter.Hidden types = null;
            FieldsOuter.Hidden fields = null;
            Foreign.Hidden foreign = null;
            com.acme.PackageOnly closed = null;
          }
        }
        """);
    // The outer classes are imported: javac attaches the annotations of a class file only after
    // it is completed, so a nested type reached by the first mention of its outer class is not
    // seen as opened.
    Path tests = dir.resolve("checkout/src/test");

    List<String> without =
        compileSources(
            false,
            List.of(tests),
            Files.createDirectories(dir.resolve("out-without")),
            List.of(main, pricing));
    List<String> with =
        compileSources(
            true,
            List.of(tests),
            Files.createDirectories(dir.resolve("out-with")),
            List.of(main, pricing));

    assertThat(without).hasSizeGreaterThanOrEqualTo(6);
    // Deep is nested in a nested type and FieldsOuter selects no types; Foreign belongs to another
    // module, and a top-level class that is not public stays closed.
    assertThat(with)
        .containsExactlyInAnyOrder(
            "OuterTest.java:9", "OuterTest.java:11", "OuterTest.java:12", "OuterTest.java:13");
  }

  @Test
  void anOpenedTypeReachedWithoutItsNameStaysClosedForATestWithoutTheGrant() throws Exception {
    // The build checks Session also as the type a member is selected from: GB0201 in OtherTest.
    Path library = dir.resolve("library");
    Files.createDirectories(library);
    write(
        "lib/com/acme/sdk/Client.java",
        """
        package com.acme.sdk;
        public class Client {
          public Session session() { return new Session(); }
          public static PublicSession publicSession() { return new PublicSession(); }
          private static class Session {
            public static Session create() { return new Session(); }
            public void close() {}
          }
          public static class PublicSession extends Session {}
        }
        """);
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of())).isEmpty();
    write(
        "src/test/java/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Client$Session")
        class ClientTest {
          void use(Client client) {
            client.session().close();
            Runnable reference = client.session()::close;
          }
        }
        """);
    write(
        "src/test/java/com/acme/OtherTest.java",
        """
        package com.acme;
        import static com.acme.sdk.Client.Session.create;
        import com.acme.sdk.Client;
        class OtherTest {
          void use(Client client) {
            create();
            client.session().close();
            Runnable reference = client.session()::close;
          }
        }
        """);
    write(
        "src/test/java/com/acme/PublicTest.java",
        """
        package com.acme;
        import static com.acme.sdk.Client.PublicSession.create;
        import com.acme.sdk.Client;
        class PublicTest {
          void use() {
            create();
            Client.publicSession().close();
            Runnable reference = Client.publicSession()::close;
          }
        }
        """);

    assertThat(compile(true, List.of(library)))
        .containsExactlyInAnyOrder(
            "OtherTest.java:2", "OtherTest.java:6", "OtherTest.java:7", "OtherTest.java:8");
  }

  @Test
  void glassBoxForOpensTheNestedTypesItSelectsAndTheTypesOnTheWayToADeclaredNestedType()
      throws Exception {
    Path library = dir.resolve("library");
    Files.createDirectories(library);
    write(
        "lib/com/acme/sdk/Client.java",
        """
        package com.acme.sdk;
        public class Client {
          private static class Token {}
          private static class Secret {}
          private static class Vault { private static class Key {} }
        }
        """);
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of())).isEmpty();
    write(
        "src/test/java/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = Client.class, types = "Token")
        class ClientTest {
          Client.Token token;
          Client.Secret secret;
        }
        """);
    write(
        "src/test/java/com/acme/VaultTest.java",
        """
        package com.acme;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Client$Vault$Key")
        class VaultTest {
          com.acme.sdk.Client.Vault.Key key;
          com.acme.sdk.Client.Token token;
        }
        """);

    List<String> without = compile(false, List.of(library));
    List<String> with = compile(true, List.of(library));

    assertThat(without).hasSizeGreaterThanOrEqualTo(4);
    // Token is selected by the types of its enclosing type, Vault lies on the way to the declared
    // Key; Secret is not selected, and the declaration of VaultTest does not reach Token.
    assertThat(with).containsExactlyInAnyOrder("ClientTest.java:7", "VaultTest.java:6");
  }

  @Test
  void glassBoxForOpensMembersOfAGenericLibraryClassReachedThroughAParameterizedType()
      throws Exception {
    Path library = dir.resolve("library");
    Files.createDirectories(library);
    write(
        "lib/com/acme/sdk/Box.java",
        """
        package com.acme.sdk;
        public class Box<T> {
          private void reset() {}
          private Box(T value) {}
          public static <T> Box<T> of(T value) { return new Box<>(value); }
        }
        """);
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of())).isEmpty();
    write(
        "src/test/java/com/acme/BoxTest.java",
        """
        package com.acme;
        import com.acme.sdk.Box;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = Box.class, methods = "reset", constructors = "\\\\(java\\\\.lang\\\\.Object\\\\)")
        class BoxTest {
          void use(Box<String> box) {
            box.reset();
            Box<String> made = new Box<String>("x");
          }
        }
        """);

    assertThat(compile(false, List.of(library))).hasSizeGreaterThanOrEqualTo(2);
    assertThat(compile(true, List.of(library))).isEmpty();
  }

  @Test
  void testCodeExtendsSealedTypesOpenedWithUnsealAndMainCodeDoesNot() throws Exception {
    write(
        "src/main/java/com/acme/Shape.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(unseal = true)
        public abstract sealed class Shape permits Circle {}
        """);
    write(
        "src/main/java/com/acme/Circle.java",
        "package com.acme; public final class Circle extends Shape {}\n");
    write(
        "src/main/java/com/acme/Kept.java",
        "package com.acme; public sealed interface Kept permits Only {}\n");
    write(
        "src/main/java/com/acme/Only.java",
        "package com.acme; public final class Only implements Kept {}\n");
    write(
        "src/main/java/com/acme/Rogue.java",
        "package com.acme; final class Rogue extends Shape {}\n");
    // No anonymous subclass: ECJ 3.46 fails with an internal error on one, with or without
    // GlassBox.
    write(
        "src/test/java/com/acme/t/ShapeTest.java",
        """
        package com.acme.t;
        class ShapeTest {
          static final class Square extends com.acme.Shape {}
          static class Open extends com.acme.Shape {}
          Object local() {
            class Local extends com.acme.Shape {}
            return new com.acme.Shape() {};
          }
          static final class Sneaky implements com.acme.Kept {}
        }
        """);

    List<String> without = compile(false, List.of());
    List<String> with = compile(true, List.of());

    // Without the agent ECJ fails on ShapeTest. Whether it still reports Rogue after that
    // internal error depends on the order it reads the units in (it did not on JDK 27, Windows).
    assertThat(without).anyMatch(problem -> problem.startsWith("ShapeTest.java:"));
    // Main code and types without unseal keep their errors; so do anonymous subclasses, which ECJ
    // cannot compile against a sealed type (it replaces the supertype after the problem).
    assertThat(with).containsOnly("Rogue.java:1", "ShapeTest.java:7", "ShapeTest.java:9");
  }

  @Test
  void localAndAnonymousSubclassesOfSealedTypesAreReportedInsteadOfCrashingTheCompiler()
      throws Exception {
    // ECJ fails with an internal error (NullPointerException in SourceTypeBinding.setSuperClass)
    // when the sealed type was compiled earlier in the same run; the agent guards against it. Its
    // source root is compiled first, so that is always the case.
    write(
        "sealed/com/acme/Shape.java",
        "package com.acme; public sealed class Shape permits Circle {}\n");
    write(
        "sealed/com/acme/Circle.java",
        "package com.acme; public final class Circle extends Shape {}\n");
    write(
        "src/main/java/com/acme/Use.java",
        """
        package com.acme;
        class Use {
          Object anonymous() { return new Shape() {}; }
          Object local() { class Named extends Shape {} return new Named(); }
        }
        """);

    List<String> with =
        compileSources(
            true,
            false,
            List.of(dir.resolve("sealed"), dir.resolve("src")),
            Files.createDirectories(dir.resolve("with")),
            List.of());

    assertThat(with).containsExactlyInAnyOrder("Use.java:3", "Use.java:4");
  }

  @Test
  void theAgentLoadedTwiceUnderTwoJarNamesWorksAsOnce() throws Exception {
    write(
        "src/main/java/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox private int state;
          private int hidden;
        }
        """);
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state + calc.hidden; }
        }
        """);
    List<String> once = compile(true, List.of());
    furtherAgents.add(
        Files.copy(
            Path.of(System.getProperty("glassbox.jdtAgent")), dir.resolve("renamed-agent.jar")));

    List<String> twice =
        compileSources(
            true,
            false,
            List.of(dir.resolve("src")),
            Files.createDirectories(dir.resolve("twice")),
            List.of());

    assertThat(once).containsExactly("CalcTest.java:3");
    assertThat(twice).isEqualTo(once);
  }

  @Test
  void aModuleWhoseDependencyWasBuiltWithGlassBoxButDoesNotUseItIsNotOpened() throws Exception {
    // The module's main classes carry the retained @GlassBox annotation, so the compiler resolves
    // the annotation type as a missing type from them; that is no GlassBox on the module's own
    // classpath.
    write(
        "pricing/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc { @GlassBox private int state; }
        """);
    Path pricing = Files.createDirectories(dir.resolve("checkout/build/classes/java/main"));
    assertThat(compileSources(false, List.of(dir.resolve("pricing")), pricing, List.of()))
        .isEmpty();
    write(
        "checkout/src/test/java/com/shop/CheckoutTest.java",
        """
        package com.shop;
        class CheckoutTest { int use(com.acme.Calc c) { return c.state; } }
        """);

    List<String> with =
        compileSources(
            true,
            false,
            false,
            List.of(dir.resolve("checkout")),
            Files.createDirectories(dir.resolve("checkout-out")),
            List.of(pricing));

    // Opened, the access would not be reported as invisible. (The compiler also reports the
    // missing annotation type of the dependency's class once annotations are stored.)
    assertThat(with).containsOnly("CheckoutTest.java:2");
    assertThat(output).contains("The field Calc.state is not visible");
  }

  @Test
  void aGlassBoxMemberOfAnotherModuleStaysClosedForATestOfAModuleThatUsesGlassBox()
      throws Exception {
    // docs/ide.md: the build tests every other module against its original classes, so only the
    // tests of the declaring module see a member @GlassBox opens.
    write(
        "pricing/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc { @GlassBox private int state; }
        """);
    Path pricing = Files.createDirectories(dir.resolve("pricing-out"));
    assertThat(compileSources(false, List.of(dir.resolve("pricing")), pricing, List.of()))
        .isEmpty();
    write(
        "checkout/src/test/java/com/shop/CheckoutTest.java",
        """
        package com.shop;
        class CheckoutTest { int use(com.acme.Calc c) { return c.state; } }
        """);

    List<String> with =
        compileSources(
            true,
            List.of(dir.resolve("checkout")),
            Files.createDirectories(dir.resolve("checkout-out")),
            List.of(pricing));

    assertThat(with).containsOnly("CheckoutTest.java:2");
    assertThat(output).contains("The field Calc.state is not visible");
  }

  @Test
  void theMainCodeOfTheSameModuleIsOpenedAsSourceAndAsItsOwnOutput() throws Exception {
    write("checkout/build.gradle.kts", "");
    write(
        "checkout/src/main/java/com/shop/Cart.java",
        """
        package com.shop;
        import com.macstab.glassbox.GlassBox;
        public class Cart { @GlassBox private int items; }
        """);
    write(
        "checkout/src/test/java/com/shop/other/CartTest.java",
        """
        package com.shop.other;
        class CartTest { int use(com.shop.Cart c) { return c.items; } }
        """);
    Path main = Files.createDirectories(dir.resolve("checkout/build/classes/java/main"));
    assertThat(compileSources(false, List.of(dir.resolve("checkout/src/main")), main, List.of()))
        .isEmpty();

    List<String> asSource =
        compileSources(
            true,
            List.of(dir.resolve("checkout/src")),
            Files.createDirectories(dir.resolve("out-source")),
            List.of());
    List<String> asOutput =
        compileSources(
            true,
            List.of(dir.resolve("checkout/src/test")),
            Files.createDirectories(dir.resolve("out-output")),
            List.of(main));

    assertThat(asSource).isEmpty();
    assertThat(asOutput).isEmpty();
  }

  @Test
  void aModuleNestedInTheAccessingProjectIsAnotherModule() throws Exception {
    // A Gradle root project with tests of its own and a subproject in a directory below it.
    write("settings.gradle.kts", "");
    write("pricing/build.gradle.kts", "");
    write(
        "pricing/src/main/java/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc { @GlassBox private int state; }
        """);
    Path pricing = Files.createDirectories(dir.resolve("pricing/build/classes/java/main"));
    assertThat(compileSources(false, List.of(dir.resolve("pricing/src/main")), pricing, List.of()))
        .isEmpty();
    write(
        "src/test/java/com/shop/RootTest.java",
        """
        package com.shop;
        class RootTest { int use(com.acme.Calc c) { return c.state; } }
        """);

    List<String> with =
        compileSources(
            true,
            List.of(dir.resolve("src/test")),
            Files.createDirectories(dir.resolve("root-out")),
            List.of(pricing));

    assertThat(with).containsOnly("RootTest.java:2");
  }

  @Test
  void aModuleWithoutGlassBoxStillSeesTheSealedErrorOfAnUnsealTypeOfItsDependency()
      throws Exception {
    write(
        "pricing/com/acme/Shape.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(unseal = true)
        public abstract sealed class Shape permits Circle {}
        """);
    write(
        "pricing/com/acme/Circle.java",
        "package com.acme; public final class Circle extends Shape {}\n");
    Path pricing = Files.createDirectories(dir.resolve("pricing-out"));
    assertThat(compileSources(false, List.of(dir.resolve("pricing")), pricing, List.of()))
        .isEmpty();
    write(
        "checkout/src/test/java/com/shop/ShapeTest.java",
        """
        package com.shop;
        final class ShapeTest extends com.acme.Shape {}
        """);

    compileSources(
        true,
        false,
        false,
        List.of(dir.resolve("checkout")),
        Files.createDirectories(dir.resolve("checkout-out")),
        List.of(pricing));

    assertThat(output).contains("as it is not a permitted subtype of Shape");
  }

  @Test
  void localAndAnonymousSubclassesOfNestedSealedTypesAreReportedInsteadOfCrashingTheCompiler()
      throws Exception {
    // A member type is a MemberTypeBinding, not a SourceTypeBinding itself; the defect is the same.
    // Its source root is compiled first, so the type is complete when the subclasses come.
    write(
        "sealed/com/acme/Outer.java",
        """
        package com.acme;
        public class Outer {
          public sealed static class Shape permits Circle {}
          public static final class Circle extends Shape {}
        }
        """);
    write(
        "src/main/java/com/acme/Use.java",
        """
        package com.acme;
        class Use {
          Object anonymous() { return new Outer.Shape() {}; }
          Object local() { class Named extends Outer.Shape {} return new Named(); }
        }
        """);

    List<String> with =
        compileSources(
            true,
            false,
            List.of(dir.resolve("sealed"), dir.resolve("src")),
            Files.createDirectories(dir.resolve("with")),
            List.of());

    assertThat(with).containsExactlyInAnyOrder("Use.java:3", "Use.java:4");
  }

  @Test
  void glassBoxForWithTheTypeNameOfAGenericLibraryClassOpensItsMembers() throws Exception {
    Path library = dir.resolve("library");
    Files.createDirectories(library);
    write(
        "lib/com/acme/sdk/Box.java",
        """
        package com.acme.sdk;
        public class Box<T> {
          private void reset() {}
          private static class Key {}
        }
        """);
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of())).isEmpty();
    write(
        "src/test/java/com/acme/BoxTest.java",
        """
        package com.acme;
        import com.acme.sdk.Box;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Box", methods = "reset", types = "Key")
        class BoxTest {
          void use(Box<String> box) { box.reset(); }
          Box.Key key;
        }
        """);

    assertThat(compile(false, List.of(library))).hasSizeGreaterThanOrEqualTo(2);
    assertThat(compile(true, List.of(library))).isEmpty();
  }

  @Test
  void aConstructorPatternMatchesAParameterOfAGenericTypeByItsErasure() throws Exception {
    Path library = dir.resolve("library");
    Files.createDirectories(library);
    write(
        "lib/com/acme/sdk/Bag.java",
        """
        package com.acme.sdk;
        public class Bag {
          private Bag(java.util.List<String> all) {}
        }
        """);
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of())).isEmpty();
    write(
        "src/test/java/com/acme/BagTest.java",
        """
        package com.acme;
        import com.acme.sdk.Bag;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = Bag.class, constructors = "\\\\(java\\\\.util\\\\.List\\\\)")
        class BagTest {
          Object use() { return new Bag(java.util.List.of()); }
        }
        """);

    assertThat(compile(false, List.of(library))).isNotEmpty();
    assertThat(compile(true, List.of(library))).isEmpty();
  }

  @Test
  void aConstructorPatternNamesTheSourceParametersOfAnInnerClassAndAVarargsParameterAsArray()
      throws Exception {
    // The contract: no synthetic enclosing instance, a varargs parameter written as an array.
    Path library = dir.resolve("library");
    Files.createDirectories(library);
    write(
        "lib/com/acme/sdk/Outer.java",
        """
        package com.acme.sdk;
        public class Outer {
          public class Inner { private Inner(String name) {} }
        }
        """);
    write(
        "lib/com/acme/sdk/Many.java",
        """
        package com.acme.sdk;
        public class Many { private Many(String... names) {} }
        """);
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of())).isEmpty();
    write(
        "src/test/java/com/acme/SourceFormTest.java",
        """
        package com.acme;
        import com.acme.sdk.Many;
        import com.acme.sdk.Outer;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Outer$Inner", constructors = "\\\\(java\\\\.lang\\\\.String\\\\)")
        @GlassBoxFor(type = Many.class, constructors = "\\\\(java\\\\.lang\\\\.String\\\\[\\\\]\\\\)")
        class SourceFormTest {
          Object inner(Outer outer) { return outer.new Inner("x"); }
          Object many() { return new Many("a", "b"); }
        }
        """);
    write(
        "src/test/java/com/acme/OtherFormTest.java",
        """
        package com.acme;
        import com.acme.sdk.Many;
        import com.acme.sdk.Outer;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(typeName = "com.acme.sdk.Outer$Inner", constructors = "\\\\(com\\\\.acme\\\\.sdk\\\\.Outer, java\\\\.lang\\\\.String\\\\)")
        @GlassBoxFor(type = Many.class, constructors = "\\\\(java\\\\.lang\\\\.String\\\\.\\\\.\\\\.\\\\)")
        class OtherFormTest {
          Object inner(Outer outer) { return outer.new Inner("x"); }
          Object many() { return new Many("a", "b"); }
        }
        """);

    assertThat(compile(true, List.of(library)))
        .containsExactlyInAnyOrder("OtherFormTest.java:8", "OtherFormTest.java:9");
  }

  private List<String> compile(boolean agent, List<Path> classpath) throws Exception {
    Path out = Files.createDirectories(dir.resolve(agent ? "with" : "without"));
    return compileSources(agent, false, List.of(dir.resolve("src")), out, classpath);
  }

  private List<String> compileSources(
      boolean agent, List<Path> roots, Path out, List<Path> classpath) throws Exception {
    return compileSources(agent, false, roots, out, classpath);
  }

  private List<String> compileSources(
      boolean agent, boolean removeHooks, List<Path> roots, Path out, List<Path> classpath)
      throws Exception {
    return compileSources(agent, removeHooks, true, roots, out, classpath);
  }

  /**
   * @param testClasspath whether the compile sees the test's own classpath, GlassBox included
   */
  private List<String> compileSources(
      boolean agent,
      boolean removeHooks,
      boolean testClasspath,
      List<Path> roots,
      Path out,
      List<Path> classpath)
      throws Exception {
    List<String> sources = new ArrayList<>();
    for (Path root : roots) {
      try (Stream<Path> files = Files.walk(root)) {
        files.filter(f -> f.toString().endsWith(".java")).map(Path::toString).forEach(sources::add);
      }
    }
    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    forkedJvmArgs(command);
    if (agent) {
      command.add("-javaagent:" + System.getProperty("glassbox.jdtAgent"));
      furtherAgents.forEach(jar -> command.add("-javaagent:" + jar));
    }
    if (removeHooks) {
      // Listed after the GlassBox agent: its premain runs after JdtHook.publish, but before ECJ's
      // woven classes initialize and fetch the hooks.
      command.add("-javaagent:" + hookRemoverAgent());
    }
    command.addAll(
        List.of(
            "-cp",
            System.getProperty("glassbox.ecj"),
            "org.eclipse.jdt.internal.compiler.batch.Main",
            "-17",
            "-proc:none",
            "-nowarn",
            "-d",
            out.toString(),
            "-cp",
            String.join(
                File.pathSeparator,
                Stream.concat(
                        classpath.stream().map(Path::toString),
                        testClasspath
                            ? Stream.of(System.getProperty("java.class.path"))
                            : Stream.<String>empty())
                    .toList())));
    command.addAll(sources);
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    process.waitFor();
    if (agent) {
      // Without the agent, ECJ itself may fail with an internal error (see the sealed tests).
      assertThat(output).doesNotContain("Exception", "GlassBox: cannot instrument");
    }
    List<String> errors = new ArrayList<>();
    Matcher matcher = ERROR.matcher(output);
    while (matcher.find()) {
      errors.add(Path.of(matcher.group(1)).getFileName() + ":" + matcher.group(2));
    }
    return errors;
  }

  private void write(String path, String source) throws IOException {
    Path file = dir.resolve(path);
    Files.createDirectories(file.getParent());
    Files.writeString(file, source);
  }

  /**
   * Builds a tiny second agent, compiled on the fly, whose {@code premain} clears the hooks {@link
   * JdtHook#publish} created: the only way to see the woven pass-through fallback without a
   * test-only switch in production code.
   */
  private Path hookRemoverAgent() throws Exception {
    Path work = Files.createDirectories(dir.resolve("hook-remover"));
    Path source = work.resolve("HookRemover.java");
    Files.writeString(
        source,
        """
        import java.lang.instrument.Instrumentation;
        import java.lang.reflect.Field;
        public final class HookRemover {
          public static void premain(String arguments, Instrumentation instrumentation)
              throws ReflectiveOperationException {
            Field handles = Class.forName("%s").getDeclaredField("handles");
            handles.setAccessible(true);
            handles.set(null, null);
          }
        }
        """
            .formatted(JdtHook.class.getName()));
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    int result = compiler.run(null, null, null, "-d", work.toString(), source.toString());
    if (result != 0) {
      throw new IllegalStateException("GlassBox: cannot compile the test's hook remover agent");
    }
    Path jarFile = work.resolve("hook-remover.jar");
    Manifest manifest = new Manifest();
    manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
    manifest.getMainAttributes().put(new Attributes.Name("Premain-Class"), "HookRemover");
    try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(jarFile), manifest)) {
      jar.putNextEntry(new JarEntry("HookRemover.class"));
      jar.write(Files.readAllBytes(work.resolve("HookRemover.class")));
      jar.closeEntry();
    }
    return jarFile;
  }

  /** The build's coverage agent for the forked compiler, when the build measures coverage. */
  private static void forkedJvmArgs(List<String> command) {
    String coverage = System.getProperty("glassbox.forkedJvmArgs");
    if (coverage != null && !coverage.isBlank()) {
      command.add(coverage);
    }
  }
}
