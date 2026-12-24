/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Declaration;

class DeclarationScannerTest {

  private static final Map<String, String> LIBRARY =
      Map.of(
          "com/acme/sdk/Client.java",
          """
          package com.acme.sdk;
          public class Client { static class Session {} }
          """,
          "com/acme/sdk/Pool.java",
          "package com.acme.sdk; public class Pool {}",
          "com/acme/other/Pool.java",
          "package com.acme.other; public class Pool {}",
          "com/acme/Local.java",
          "package com.acme; public class Local {}");

  @TempDir Path dir;
  private Path classes;

  @BeforeEach
  void compileLibrary() {
    classes = PluginCompiler.compile(dir.resolve("lib"), 17, LIBRARY, false).classes();
  }

  @Test
  void findsDeclarationsOnFieldsParametersVariablesAndTypes() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;
            import com.macstab.glassbox.api.Access;
            import com.macstab.glassbox.api.GlassBoxFor;
            import com.macstab.glassbox.api.Visibility;
            import java.util.List;

            @GlassBoxFor(type = Client.class, constructors = "\\\\(\\\\)")
            @GlassBoxFor(typeName = "com.acme.sdk.Client$Session")
            class ClientTest {
              @GlassBoxFor(methods = {"reset", "ping"}, visibility = Visibility.PACKAGE)
              private Client client;

              @GlassBoxFor(fields = "size", allow = {Access.READ}, inherited = true)
              List<Client> clients;

              void test(@GlassBoxFor Client.Session session) {
                @GlassBoxFor(reason = "local") Local local = null;
              }

              class Nested {
                @com.macstab.glassbox.api.GlassBoxFor Client nested;
              }

              void anonymous() {
                new Object() {
                  @GlassBoxFor Client inAnonymous;
                };
              }
            }
            """);

    assertThat(found)
        .extracting(Declaration::testClass, Declaration::type, Declaration::line)
        .containsExactly(
            tuple("com.acme.ClientTest", "com.acme.sdk.Client", 9L),
            tuple("com.acme.ClientTest", "com.acme.sdk.Client$Session", 10L),
            tuple("com.acme.ClientTest", "com.acme.sdk.Client", 12L),
            tuple("com.acme.ClientTest", "java.util.List", 15L),
            tuple("com.acme.ClientTest", "com.acme.sdk.Client$Session", 18L),
            tuple("com.acme.ClientTest", "com.acme.Local", 19L),
            tuple("com.acme.ClientTest$Nested", "com.acme.sdk.Client", 23L),
            tuple("com.acme.ClientTest", "com.acme.sdk.Client", 28L));
    assertThat(found.get(0).attributes()).containsExactly(Map.entry("constructors", "\\(\\)"));
    assertThat(found.get(2).attributes())
        .containsExactly(
            Map.entry("methods", List.of("reset", "ping")), Map.entry("visibility", "PACKAGE"));
    assertThat(found.get(3).attributes())
        .containsExactly(
            Map.entry("fields", "size"),
            Map.entry("allow", List.of("READ")),
            Map.entry("inherited", true));
    assertThat(found.get(0).source()).isEqualTo("com/acme/ClientTest.java");
    assertThat(found.get(0).location()).isEqualTo("com/acme/ClientTest.java:9");
  }

  @Test
  void readsTheContainerAndOnDemandImports() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/ContainerTest.java",
            """
            package com.acme;

            import com.acme.sdk.*;
            import com.macstab.glassbox.api.*;

            @GlassBoxFor.List({
              @GlassBoxFor(type = Client.class),
              @GlassBoxFor(type = Pool.class, methods = "drain")
            })
            class ContainerTest {}
            """);

    assertThat(found)
        .extracting(Declaration::type)
        .containsExactly("com.acme.sdk.Client", "com.acme.sdk.Pool");
  }

  @Test
  void resolvesAMemberTypeThroughAStaticImport() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/StaticSingleTest.java",
            """
            package com.acme;

            import static com.acme.sdk.Client.Session;
            import com.macstab.glassbox.api.GlassBoxFor;

            class StaticSingleTest {
              @GlassBoxFor Session session;
            }
            """);

    assertThat(found).extracting(Declaration::type).containsExactly("com.acme.sdk.Client$Session");
  }

  @Test
  void resolvesAMemberTypeThroughAStaticImportOnDemand() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/StaticDemandTest.java",
            """
            package com.acme;

            import static com.acme.sdk.Client.*;
            import com.macstab.glassbox.api.GlassBoxFor;

            @GlassBoxFor(type = Session.class)
            class StaticDemandTest {
              @GlassBoxFor Session session;
            }
            """);

    assertThat(found)
        .extracting(Declaration::type)
        .containsExactly("com.acme.sdk.Client$Session", "com.acme.sdk.Client$Session");
  }

  @Test
  void aStaticImportOfAMemberThatIsNoTypeOpensNothing() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/StaticMethodTest.java",
            """
            package com.acme;

            import static com.acme.sdk.Client.reset;
            import com.macstab.glassbox.api.GlassBoxFor;

            class StaticMethodTest {
              @GlassBoxFor reset session;
            }
            """);

    assertThat(found).isEmpty();
  }

  @Test
  void aStaticImportOfAClassNotOnTheClasspathOpensNothing() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/StaticMissingTest.java",
            """
            package com.acme;

            import static com.acme.missing.Holder.Session;
            import com.macstab.glassbox.api.GlassBoxFor;

            class StaticMissingTest {
              @GlassBoxFor Session session;
            }
            """);

    assertThat(found).isEmpty();
  }

  @Test
  void skipsWhatOnlyTheCompilerCanDecide() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/SkippedTest.java",
            """
            package com.acme;

            import com.acme.other.*;
            import com.acme.sdk.*;
            import com.macstab.glassbox.api.GlassBoxFor;

            class SkippedTest {
              static final String NAME = "reset";

              @GlassBoxFor(methods = NAME) Client constant;
              @GlassBoxFor Pool ambiguous;
              @GlassBoxFor Unknown unknown;
              @GlassBoxFor SkippedTest own;
              @GlassBoxFor int primitive;
              @GlassBoxFor Client[] array;

              void test() {
                @GlassBoxFor var inferred = new Client();
              }
            }
            """);

    assertThat(found).isEmpty();
  }

  @Test
  void ignoresOtherAnnotationsNamedGlassBoxFor() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/OtherTest.java",
            """
            package com.acme;

            import com.acme.sdk.Client;
            import org.example.GlassBoxFor;

            class OtherTest {
              @GlassBoxFor Client client;
            }
            """);

    assertThat(found).isEmpty();
  }

  @Test
  void resolvesJdkTypesButNotTheClassesOfTheBuildTool() throws IOException {
    List<Declaration> found =
        scan(
            "com/acme/ToolTest.java",
            """
            package com.acme;

            import com.macstab.glassbox.api.GlassBoxFor;
            import java.util.HashMap;
            import org.assertj.core.api.Assertions;

            class ToolTest {
              @GlassBoxFor HashMap<String, String> jdk;
              @GlassBoxFor Assertions buildTool;
              @GlassBoxFor Thread.State nested;
            }
            """);

    assertThat(found)
        .extracting(Declaration::type)
        .containsExactly("java.util.HashMap", "java.lang.Thread$State");
  }

  @Test
  void readsTheSourcesInTheGivenEncoding() throws IOException {
    Path root = dir.resolve("src");
    Path file = root.resolve("com/acme/EncodedTest.java");
    Files.createDirectories(file.getParent());
    Files.write(
        file,
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;

        class EncodedTest {
          @GlassBoxFor(reason = "f\u00fcr den Test") Client client;
        }
        """
            .getBytes(StandardCharsets.ISO_8859_1));

    List<Declaration> found =
        DeclarationScanner.scan(
            List.of(root), List.of(file), List.of(classes), StandardCharsets.ISO_8859_1, null);

    assertThat(found).hasSize(1);
    assertThat(found.get(0).attributes()).containsEntry("reason", "f\u00fcr den Test");
  }

  @Test
  void parsesAtTheGivenSourceLevel() throws IOException {
    Path root = dir.resolve("src");
    Path file = root.resolve("com/acme/OldTest.java");
    Files.createDirectories(file.getParent());
    // "var" is a legal type name up to source level 9.
    Files.writeString(
        file,
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;

        class var {}

        class OldTest {
          @GlassBoxFor Client client;
        }
        """);

    List<Declaration> found =
        DeclarationScanner.scan(
            List.of(root), List.of(file), List.of(classes), StandardCharsets.UTF_8, 9);

    assertThat(found).extracting(Declaration::testClass).containsExactly("com.acme.OldTest");
  }

  @Test
  void aSourceLevelTheCompilerNoLongerSupportsFallsBackToTheNewestOne() throws IOException {
    Path root = dir.resolve("src");
    Path file = root.resolve("com/acme/AncientTest.java");
    Files.createDirectories(file.getParent());
    Files.writeString(
        file,
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;

        class AncientTest {
          @GlassBoxFor Client client;
        }
        """);

    // Level 7 is no longer accepted by current compilers; the scan must not come back empty.
    List<Declaration> found =
        DeclarationScanner.scan(
            List.of(root), List.of(file), List.of(classes), StandardCharsets.UTF_8, 7);

    assertThat(found).extracting(Declaration::testClass).containsExactly("com.acme.AncientTest");
  }

  @Test
  void aSourceLevelNewerThanTheCompilerFallsBackToTheNewestOne() throws IOException {
    Path root = dir.resolve("src");
    Path file = root.resolve("com/acme/FutureTest.java");
    Files.createDirectories(file.getParent());
    Files.writeString(
        file,
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;

        class FutureTest {
          @GlassBoxFor Client client;
        }
        """);

    // javac refuses a release it does not know when the task is created, not while parsing.
    List<Declaration> found =
        DeclarationScanner.scan(
            List.of(root), List.of(file), List.of(classes), StandardCharsets.UTF_8, 999);

    assertThat(found)
        .extracting(Declaration::testClass, Declaration::type)
        .containsExactly(tuple("com.acme.FutureTest", "com.acme.sdk.Client"));
  }

  @Test
  void aClasspathFileThatIsNoArchiveIsSkippedLikeJavacDoes() throws IOException {
    Path nativeLibrary = Files.writeString(dir.resolve("libnative.so"), "not an archive");
    Path root = dir.resolve("src");
    Path file = root.resolve("com/acme/ClientTest.java");
    Files.createDirectories(file.getParent());
    Files.writeString(
        file,
        """
        package com.acme;

        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;

        class ClientTest {
          @GlassBoxFor Client client;
        }
        """);

    // javac compiles with this classpath: it skips a file on it that is no archive.
    List<Declaration> found =
        DeclarationScanner.scan(List.of(root), List.of(file), List.of(classes, nativeLibrary));

    assertThat(found).extracting(Declaration::type).containsExactly("com.acme.sdk.Client");
  }

  private List<Declaration> scan(String path, String source) throws IOException {
    Path root = dir.resolve("src");
    Path file = root.resolve(path);
    Files.createDirectories(file.getParent());
    Files.writeString(file, source);
    List<Path> sources = new ArrayList<>(List.of(file));
    return DeclarationScanner.scan(List.of(root), sources, List.of(classes));
  }
}
