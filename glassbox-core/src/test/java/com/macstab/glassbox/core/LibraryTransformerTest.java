/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static com.macstab.glassbox.core.Bytecode.isPackagePrivate;
import static com.macstab.glassbox.core.Bytecode.isPrivate;
import static com.macstab.glassbox.core.Bytecode.isPublic;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.assertj.core.api.Assertions;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import com.macstab.glassbox.rules.AccessKind;
import com.macstab.glassbox.rules.Declaration;
import com.macstab.glassbox.rules.Diagnostic;
import com.macstab.glassbox.rules.OpenedElement;
import com.macstab.glassbox.rules.PatternList;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.RuleId;
import com.macstab.glassbox.rules.Severity;
import com.macstab.glassbox.rules.Visibility;

class LibraryTransformerTest {

  private static final Map<String, String> LIBRARY =
      Map.of(
          "com/acme/sdk/Client.java",
          """
          package com.acme.sdk;

          public class Client extends Base {
            private int retries;
            private final String url;

            Client(String url) { this.url = url; }

            private void reset() { retries = 0; }

            static String version() { return "1"; }

            private static class Session {
              private Session() {}
            }
          }
          """,
          "com/acme/sdk/Base.java",
          """
          package com.acme.sdk;

          class Base {
            private int baseCounter;
          }
          """);

  @TempDir Path dir;

  @Test
  void opensDeclaredMembersInACopyOfTheSignedJar() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    byte[] originalJar = Files.readAllBytes(jar);

    LibraryReport report =
        transform(
            List.of(
                declaration(
                    "com.acme.ClientTest",
                    Map.of("methods", List.of("reset"), "fields", List.of("retries")))),
            List.of(jar));

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .containsExactly(Tuple.tuple(RuleId.GB0304, Severity.WARN));
    assertThat(report.replacements()).hasSize(1);
    Path copy = report.replacements().get(0).copy();
    assertThat(report.replacements().get(0).original()).isEqualTo(jar);
    // Same file name, so an automatic module keeps its name on the module path.
    assertThat(copy).isEqualTo(dir.resolve("out/entries/000/sdk.jar"));
    Map<String, byte[]> original = entries(jar);
    Map<String, byte[]> opened = entries(copy);

    ClassReader client = new ClassReader(opened.get("com/acme/sdk/Client.class"));
    assertThat(isPublic(fieldAccess(client, "retries"))).isTrue();
    assertThat(isPrivate(fieldAccess(client, "url"))).isTrue();
    assertThat(isPublic(methodAccess(client, "reset"))).isTrue();
    assertThat(isPackagePrivate(methodAccess(client, "version"))).isTrue();
    assertThat(opened.get("com/acme/sdk/Base.class"))
        .isEqualTo(original.get("com/acme/sdk/Base.class"));
    assertThat(opened.keySet())
        .doesNotContain("META-INF/SIGNER.SF", "META-INF/SIGNER.RSA")
        .contains("com/acme/sdk/Client$Session.class");
    assertThat(new String(opened.get("META-INF/MANIFEST.MF"), StandardCharsets.UTF_8))
        .contains("Implementation-Title: sdk")
        .doesNotContain("Digest");
    assertThat(Files.readAllBytes(jar)).isEqualTo(originalJar);
    assertThat(Bytecode.verify(opened.get("com/acme/sdk/Client.class"))).isEmpty();

    assertThat(report.opened().all())
        .extracting(e -> e.element().displayName(), OpenedElement::origin)
        .containsExactlyInAnyOrder(
            Tuple.tuple("com.acme.sdk.Client.reset()", OpenedElement.Origin.GLASSBOX_FOR),
            Tuple.tuple("com.acme.sdk.Client.retries", OpenedElement.Origin.GLASSBOX_FOR));
    assertThat(Files.readAllBytes(dir.resolve("out/opened/com/acme/sdk/Client.class")))
        .isEqualTo(opened.get("com/acme/sdk/Client.class"));
    assertThat(Files.readAllBytes(dir.resolve("out/original/com/acme/sdk/Client.class")))
        .isEqualTo(original.get("com/acme/sdk/Client.class"));
    org.objectweb.asm.tree.ClassNode marked = new org.objectweb.asm.tree.ClassNode();
    new org.objectweb.asm.ClassReader(opened.get("com/acme/sdk/Client.class")).accept(marked, 0);
    assertThat(marked.invisibleAnnotations)
        .extracting(annotation -> annotation.desc)
        .containsExactly("Lcom/macstab/glassbox/internal/GlassBoxOpened;");

    // javac accepts test code against the copy and rejects it against the original.
    Map<String, String> test =
        Map.of(
            "com/acme/ClientTest.java",
            """
            package com.acme;

            class ClientTest {
              int use(com.acme.sdk.Client client) { client.reset(); return client.retries; }
            }
            """);
    assertThat(Fixtures.tryCompile(dir.resolve("with"), 17, test, copy).success()).isTrue();
    assertThat(Fixtures.tryCompile(dir.resolve("without"), 17, test, jar).success()).isFalse();
  }

  @Test
  void aDeclarationWithoutAReasonFailsTheBuildUnlessTheSeverityIsLowered() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    Declaration unexplained =
        new Declaration(
            "com.acme.ClientTest",
            "com.acme.sdk.Client",
            Map.of("methods", List.of("reset"), "reason", " "),
            "com/acme/ClientTest.java",
            7);
    Options lenient =
        Options.defaults()
            .withPolicy(Policy.builder().severity(RuleId.GB0112, Severity.WARN).build());

    LibraryReport strict =
        LibraryTransformer.transform(
            List.of(unexplained),
            List.of(jar),
            List.of(),
            dir.resolve("strict"),
            Options.defaults());
    LibraryReport warned =
        LibraryTransformer.transform(
            List.of(unexplained), List.of(jar), List.of(), dir.resolve("warned"), lenient);

    assertThat(strict.hasErrors()).isTrue();
    assertThat(strict.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::message)
        .contains(
            Tuple.tuple(
                RuleId.GB0112, "a reason is required: add reason = \"why the test needs this\""));
    assertThat(warned.hasErrors()).isFalse();
    assertThat(warned.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::severity)
        .contains(Tuple.tuple(RuleId.GB0112, Severity.WARN));
  }

  @Test
  void raisingGB0304ToErrorStopsTheWrite() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    Options error =
        Options.defaults()
            .withPolicy(Policy.builder().severity(RuleId.GB0304, Severity.ERROR).build());

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(declaration("com.acme.ClientTest", Map.of("methods", List.of("reset")))),
            List.of(jar),
            List.of(),
            dir.resolve("out"),
            error);

    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0304);
    assertThat(report.replacements()).isEmpty();
    try (Stream<Path> files = Files.list(dir.resolve("out"))) {
      assertThat(files).isEmpty();
    }
  }

  @Test
  void opensTheUnionOfAllDeclarationsAndRemembersWhoDeclaredWhat() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));

    LibraryReport report =
        transform(
            List.of(
                declaration(
                    "com.acme.ATest",
                    Map.of("methods", List.of("reset"), "fields", List.of("retries"))),
                declaration(
                    "com.acme.BTest",
                    Map.of(
                        "fields",
                        List.of("retries"),
                        "allow",
                        List.of("READ"),
                        "visibility",
                        "PACKAGE"))),
            List.of(jar));

    OpenedElement retries = report.opened().field("com.acme.sdk.Client", "retries").orElseThrow();
    OpenedElement reset =
        report.opened().method("com.acme.sdk.Client", "reset", "()V").orElseThrow();
    assertThat(retries.target()).isEqualTo(Visibility.PUBLIC);
    assertThat(retries.grants())
        .extracting(OpenedElement.Grant::testClass, g -> g.allow().toString())
        .containsExactly(
            Tuple.tuple("com.acme.ATest", "[]"), Tuple.tuple("com.acme.BTest", "[READ]"));
    assertThat(reset.grants())
        .extracting(OpenedElement.Grant::testClass)
        .containsExactly("com.acme.ATest");
  }

  @Test
  void mergesTwoDeclarationsOfTheSameTestClassForTheSameMember() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));

    LibraryReport report =
        transform(
            List.of(
                new Declaration(
                    "com.acme.ATest",
                    "com.acme.sdk.Client",
                    Map.of(
                        "reason",
                        "exercised by the test",
                        "fields",
                        List.of("retries"),
                        "allow",
                        List.of("READ"),
                        "deny",
                        List.of("CALL", "WRITE")),
                    "A.java",
                    3),
                new Declaration(
                    "com.acme.ATest",
                    "com.acme.sdk.Client",
                    Map.of(
                        "reason",
                        "exercised by the test",
                        "fields",
                        List.of("retries"),
                        "allow",
                        List.of("WRITE"),
                        "deny",
                        List.of("CALL")),
                    "A.java",
                    9)),
            List.of(jar));

    OpenedElement retries = report.opened().field("com.acme.sdk.Client", "retries").orElseThrow();
    assertThat(retries.grants())
        .singleElement()
        .satisfies(grant -> {
          assertThat(grant.testClass()).isEqualTo("com.acme.ATest");
          // The first declaration allows READ, the second WRITE: the union allows both, not
          // "allow everything".
          assertThat(grant.allow()).containsExactlyInAnyOrder(AccessKind.READ, AccessKind.WRITE);
          assertThat(grant.deny()).isEmpty();
        });
  }

  @Test
  void constructorPatternsMatchTheSourceParameterListWithoutTheEnclosingInstance()
      throws IOException {
    Path jar = Fixtures.compile(dir.resolve("inner"), 17, Map.of("com/acme/sdk/Outer.java", OUTER));

    // The form the docs give and the IDE fixes write: the source parameters, a varargs parameter
    // as an array, never the enclosing instance javac adds to an inner class's descriptor.
    LibraryReport report =
        transform(
            List.of(
                constructors("com.acme.sdk.Outer$Inner", "\\(java\\.lang\\.String\\)"),
                constructors("com.acme.sdk.Outer$Spread", "\\(int, java\\.lang\\.String\\[\\]\\)"),
                constructors("com.acme.sdk.Outer$Nested", "\\(java\\.lang\\.String\\)")),
            List.of(jar));

    assertThat(report.diagnostics()).extracting(Diagnostic::rule).doesNotContain(RuleId.GB0203);
    assertThat(report.opened().all())
        .filteredOn(e -> e.element().name().equals("<init>"))
        .extracting(e -> e.element().ownerName() + e.element().descriptor())
        .containsExactlyInAnyOrder(
            "com.acme.sdk.Outer$Inner(Lcom/acme/sdk/Outer;Ljava/lang/String;)V",
            "com.acme.sdk.Outer$Spread(Lcom/acme/sdk/Outer;I[Ljava/lang/String;)V",
            "com.acme.sdk.Outer$Nested(Ljava/lang/String;)V");
  }

  @Test
  void aConstructorPatternThatNamesTheEnclosingInstanceMatchesNothing() throws IOException {
    Path jar = Fixtures.compile(dir.resolve("inner"), 17, Map.of("com/acme/sdk/Outer.java", OUTER));

    LibraryReport report =
        transform(
            List.of(
                constructors(
                    "com.acme.sdk.Outer$Inner",
                    "\\(com\\.acme\\.sdk\\.Outer, java\\.lang\\.String\\)")),
            List.of(jar));

    assertThat(report.diagnostics()).extracting(Diagnostic::rule).contains(RuleId.GB0203);
  }

  private static final String OUTER =
      """
      package com.acme.sdk;

      public class Outer {
        public class Inner {
          private Inner(String name) {}
        }

        public class Spread {
          private Spread(int first, String... rest) {}
        }

        public static class Nested {
          private Nested(String name) {}
        }
      }
      """;

  private static Declaration constructors(String typeName, String pattern) {
    return new Declaration(
        "com.acme.InnerTest",
        typeName,
        Map.of("reason", "exercised by the test", "constructors", List.of(pattern)),
        "com/acme/InnerTest.java",
        5);
  }

  @Test
  void mergedDeclarationsOfOneTestClassNeverAllowAKindNeitherAllows() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));

    LibraryReport report =
        transform(
            List.of(
                new Declaration(
                    "com.acme.ATest",
                    "com.acme.sdk.Client",
                    Map.of(
                        "reason", "exercised by the test",
                        "fields", List.of("retries"),
                        "deny", List.of("WRITE")),
                    "A.java",
                    3),
                new Declaration(
                    "com.acme.ATest",
                    "com.acme.sdk.Client",
                    Map.of(
                        "reason", "exercised by the test",
                        "fields", List.of("retries"),
                        "allow", List.of("READ")),
                    "A.java",
                    9)),
            List.of(jar));

    OpenedElement retries = report.opened().field("com.acme.sdk.Client", "retries").orElseThrow();
    // The first declaration allows everything but WRITE, the second only READ: neither allows
    // WRITE, so their union must not either.
    assertThat(retries.grants())
        .singleElement()
        .satisfies(grant -> assertThat(grant.allows(AccessKind.WRITE)).isFalse());
  }

  @Test
  void mergedDeclarationsOfOneTestClassAllowEverythingWhenOneOfThemDoes() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));

    LibraryReport report =
        transform(
            List.of(
                new Declaration(
                    "com.acme.ATest",
                    "com.acme.sdk.Client",
                    Map.of("reason", "exercised by the test", "fields", List.of("retries")),
                    "A.java",
                    3),
                new Declaration(
                    "com.acme.ATest",
                    "com.acme.sdk.Client",
                    Map.of(
                        "reason", "exercised by the test",
                        "fields", List.of("retries"),
                        "allow", List.of("READ")),
                    "A.java",
                    9)),
            List.of(jar));

    OpenedElement retries = report.opened().field("com.acme.sdk.Client", "retries").orElseThrow();
    assertThat(retries.grants())
        .singleElement()
        .satisfies(grant -> {
          assertThat(grant.allow()).as("empty means every kind").isEmpty();
          assertThat(grant.deny()).isEmpty();
        });
  }

  @Test
  void withoutSelectionAllDeclaredMembersAndNestedTypesAreOpened() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));

    LibraryReport report =
        transform(List.of(declaration("com.acme.ClientTest", Map.of())), List.of(jar));

    assertThat(report.hasErrors()).as(report.diagnostics().toString()).isFalse();
    Map<String, byte[]> opened = entries(report.replacements().get(0).copy());
    ClassReader client = new ClassReader(opened.get("com/acme/sdk/Client.class"));
    assertThat(isPublic(fieldAccess(client, "retries"))).isTrue();
    assertThat(isPublic(fieldAccess(client, "url"))).isTrue();
    assertThat(isPublic(methodAccess(client, "reset"))).isTrue();
    assertThat(isPublic(methodAccess(client, "version"))).isTrue();
    assertThat(isPublic(methodAccess(client, "<init>"))).isTrue();
    ClassReader session = new ClassReader(opened.get("com/acme/sdk/Client$Session.class"));
    assertThat(isPublic(session.getAccess())).isTrue();
    assertThat(innerClassAccess(client, "com/acme/sdk/Client$Session") & Opcodes.ACC_PUBLIC)
        .isNotZero();
    // Members of the superclass need inherited = true.
    ClassReader base = new ClassReader(opened.get("com/acme/sdk/Base.class"));
    assertThat(isPrivate(fieldAccess(base, "baseCounter"))).isTrue();
  }

  @Test
  void constructorsAndTypesOfASuperclassAreNeverAdvisedAsInherited() throws IOException {
    Path jar =
        Fixtures.compile(
            dir.resolve("lib"),
            17,
            Map.of(
                "com/acme/sdk/Client.java",
                "package com.acme.sdk; public class Client extends Base { Client(String url) {} }",
                "com/acme/sdk/Base.java",
                "package com.acme.sdk; class Base { Base() {} static class Helper {} }"));

    LibraryReport report =
        transform(
            List.of(
                declaration("com.acme.ClientTest", Map.of("constructors", List.of("\\(\\)"))),
                declaration("com.acme.ClientTest", Map.of("types", List.of("Helper")))),
            List.of(jar));

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule)
        .containsExactly(RuleId.GB0203, RuleId.GB0203);
  }

  @Test
  void anInvalidPatternIsReportedOnlyAsInvalid() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));

    LibraryReport report =
        transform(
            List.of(declaration("com.acme.ClientTest", Map.of("methods", List.of("reset(")))),
            List.of(jar));

    assertThat(report.diagnostics()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0105);
  }

  @Test
  void superclassMembersNeedInherited() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));

    LibraryReport without =
        transform(
            List.of(declaration("com.acme.ClientTest", Map.of("fields", List.of("baseCounter")))),
            List.of(jar));
    LibraryReport with =
        transform(
            List.of(
                declaration(
                    "com.acme.ClientTest",
                    Map.of("fields", List.of("baseCounter"), "inherited", true))),
            List.of(jar));

    assertThat(without.diagnostics()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0207);
    assertThat(without.diagnostics().get(0).element()).isEqualTo("com.acme.ClientTest");
    assertThat(without.diagnostics().get(0).message())
        .contains("matches only members of Base, a superclass of Client; add inherited = true")
        .contains("com.acme.ClientTest, com/acme/ClientTest.java:7");
    assertThat(without.replacements()).isEmpty();
    assertThat(with.hasErrors()).isFalse();
    Map<String, byte[]> opened = entries(with.replacements().get(0).copy());
    ClassReader base = new ClassReader(opened.get("com/acme/sdk/Base.class"));
    assertThat(isPublic(fieldAccess(base, "baseCounter"))).isTrue();
    assertThat(isPublic(base.getAccess())).as("the declaring class must be accessible").isTrue();
  }

  @Test
  void appliesThePolicyDenyListToInheritedSuperclasses() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    Options denied =
        Options.defaults()
            .withPolicy(
                Policy.builder()
                    .denyTargets(PatternList.of(List.of("com\\.acme\\.sdk\\.Base")))
                    .build());

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(
                declaration(
                    "com.acme.ClientTest",
                    Map.of("fields", List.of("baseCounter"), "inherited", true))),
            List.of(jar),
            List.of(),
            dir.resolve("out"),
            denied);

    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics()).extracting(Diagnostic::rule).contains(RuleId.GB0106);
    assertThat(report.replacements()).isEmpty();
  }

  @Test
  void appliesThePolicyDenyListToEnclosingTypes() throws IOException {
    Map<String, String> library =
        Map.of(
            "com/acme/sdk/Secret.java",
            """
            package com.acme.sdk;

            public class Secret {
              public static class Session {
                private int id;
              }
            }
            """);
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, library));
    Options denied =
        Options.defaults()
            .withPolicy(
                Policy.builder()
                    .denyTargets(PatternList.of(List.of("com\\.acme\\.sdk\\.Secret")))
                    .build());

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(
                new Declaration(
                    "com.acme.T",
                    "com.acme.sdk.Secret$Session",
                    Map.of("reason", "exercised by the test", "fields", List.of("id")),
                    "com/acme/T.java",
                    3)),
            List.of(jar),
            List.of(),
            dir.resolve("out"),
            denied);

    assertThat(report.hasErrors()).isTrue();
    assertThat(report.diagnostics()).extracting(Diagnostic::rule).contains(RuleId.GB0106);
    assertThat(report.replacements()).isEmpty();
  }

  @Test
  void reportsTypesThatCannotBeOpened() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    Path project =
        Fixtures.compile(
            dir.resolve("main"), 17, Map.of("com/acme/Own.java", "package com.acme; class Own {}"));

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(
                new Declaration(
                    "com.acme.T",
                    "java.util.HashMap",
                    Map.of("reason", "exercised by the test"),
                    "com/acme/T.java",
                    3),
                new Declaration(
                    "com.acme.T",
                    "com.acme.Own",
                    Map.of("reason", "exercised by the test"),
                    "com/acme/T.java",
                    4),
                new Declaration(
                    "com.acme.T",
                    "com.acme.Missing",
                    Map.of("reason", "exercised by the test"),
                    "com/acme/T.java",
                    5),
                new Declaration(
                    "com.acme.T",
                    "com.acme.sdk.Client",
                    Map.of("reason", "exercised by the test", "methods", List.of("nothing.*")),
                    "com/acme/T.java",
                    6)),
            List.of(jar),
            List.of(project),
            dir.resolve("out"),
            Options.defaults());

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::element, Diagnostic::message)
        .containsExactlyInAnyOrder(
            Tuple.tuple(
                RuleId.GB0204,
                "com.acme.T",
                "java.util.HashMap is a JDK class; JDK classes cannot be opened (in com.acme.T,"
                    + " com/acme/T.java:3)"),
            Tuple.tuple(
                RuleId.GB0204,
                "com.acme.T",
                "com.acme.Own belongs to this project; open it with @GlassBox in the main code"
                    + " (in com.acme.T, com/acme/T.java:4)"),
            Tuple.tuple(
                RuleId.GB0204,
                "com.acme.T",
                "com.acme.Missing is not on the test classpath (in com.acme.T, com/acme/T.java:5)"),
            Tuple.tuple(
                RuleId.GB0203,
                "com.acme.T",
                "methods pattern \"nothing.*\" matches nothing in Client (@GlassBoxFor in com.acme.T, com/acme/T.java:6)"));
    assertThat(report.replacements()).isEmpty();
    try (Stream<Path> files = Files.list(dir.resolve("out"))) {
      assertThat(files).isEmpty();
    }
  }

  @Test
  void annotationTypesAndAnonymousClassesOfALibraryCannotBeOpened() throws IOException {
    Path jar =
        signedJar(
            Fixtures.compile(
                dir.resolve("lib"),
                17,
                Map.of(
                    "com/acme/sdk/Marker.java",
                    "package com.acme.sdk; public @interface Marker { int value(); }",
                    "com/acme/sdk/Factory.java",
                    """
                    package com.acme.sdk;

                    public class Factory {
                      public Runnable make() {
                        return new Runnable() {
                          private int runs;
                          public void run() { runs++; }
                        };
                      }
                    }
                    """)));

    LibraryReport report =
        LibraryTransformer.transform(
            List.of(
                new Declaration(
                    "com.acme.T",
                    "com.acme.sdk.Marker",
                    Map.of("reason", "exercised by the test"),
                    "com/acme/T.java",
                    3),
                new Declaration(
                    "com.acme.T",
                    "com.acme.sdk.Factory$1",
                    Map.of("reason", "exercised by the test"),
                    "com/acme/T.java",
                    4)),
            List.of(jar),
            List.of(),
            dir.resolve("out"),
            Options.defaults());

    assertThat(report.diagnostics())
        .extracting(Diagnostic::rule, Diagnostic::element, Diagnostic::message)
        .containsExactlyInAnyOrder(
            Tuple.tuple(
                RuleId.GB0204,
                "com.acme.T",
                "com.acme.sdk.Marker is an annotation type; annotation types cannot be opened"
                    + " (@GlassBoxFor in com.acme.T, com/acme/T.java:3)"),
            Tuple.tuple(
                RuleId.GB0204,
                "com.acme.T",
                "com.acme.sdk.Factory.1 is a local or anonymous class; these cannot be opened"
                    + " (@GlassBoxFor in com.acme.T, com/acme/T.java:4)"));
    assertThat(report.replacements()).isEmpty();
  }

  @Test
  void detectsDispatchConflictsInTheLibraryUnlessAccepted() throws IOException {
    Map<String, String> library = new LinkedHashMap<>();
    library.put(
        "com/acme/sdk/Engine.java",
        """
        package com.acme.sdk;

        public class Engine {
          private void step() {}
          public void run() { step(); }
        }
        """);
    library.put(
        "com/acme/sdk/Turbo.java",
        """
        package com.acme.sdk;

        public class Turbo extends Engine {
          void step() {}
        }
        """);
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, library));

    LibraryReport conflict =
        LibraryTransformer.transform(
            List.of(
                new Declaration(
                    "com.acme.T",
                    "com.acme.sdk.Engine",
                    Map.of("reason", "exercised by the test", "methods", List.of("step")),
                    "T.java",
                    1)),
            List.of(jar),
            List.of(),
            dir.resolve("conflict"),
            Options.defaults());
    LibraryReport accepted =
        LibraryTransformer.transform(
            List.of(
                new Declaration(
                    "com.acme.T",
                    "com.acme.sdk.Engine",
                    Map.of(
                        "methods",
                        List.of("step"),
                        "accept",
                        List.of("OVERRIDE"),
                        "reason",
                        "Turbo is not used"),
                    "T.java",
                    1)),
            List.of(jar),
            List.of(),
            dir.resolve("accepted"),
            Options.defaults());

    // GB0304 is detected independently of the dispatch conflict, before the decision to write.
    assertThat(conflict.diagnostics())
        .extracting(Diagnostic::rule)
        .containsExactlyInAnyOrder(RuleId.GB0301, RuleId.GB0304);
    assertThat(conflict.diagnostics())
        .anySatisfy(
            d -> assertThat(d.message()).contains("com.acme.sdk.Turbo declares the same method"));
    assertThat(accepted.diagnostics()).extracting(Diagnostic::rule).containsExactly(RuleId.GB0304);
  }

  @Test
  void copiesClassDirectoriesOfOtherProjects() {
    Path classes = Fixtures.compile(dir.resolve("lib"), 17, LIBRARY);

    LibraryReport report =
        transform(
            List.of(declaration("com.acme.ClientTest", Map.of("methods", List.of("reset")))),
            List.of(classes));

    assertThat(report.diagnostics()).isEmpty();
    Path copy = report.replacements().get(0).copy();
    assertThat(Files.isDirectory(copy)).isTrue();
    assertThat(isPublic(Bytecode.of(copy, "com/acme/sdk/Client").methodAccess("reset", "()V")))
        .isTrue();
    assertThat(Files.isRegularFile(copy.resolve("com/acme/sdk/Base.class"))).isTrue();
  }

  @Test
  void aClasspathFileThatIsNoArchiveHasNoClassAndDoesNotStopTheTransform() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    Path notZip = Files.writeString(dir.resolve("notes.txt"), "this is no archive");

    LibraryReport report =
        transform(
            List.of(declaration("com.acme.ClientTest", Map.of("methods", List.of("reset")))),
            List.of(notZip, jar));

    assertThat(report.replacements()).hasSize(1);
    assertThat(report.replacements().get(0).original()).isEqualTo(jar);
  }

  @Test
  void aCorruptJarOnTheClasspathIsReportedAndDoesNotStopTheTransform() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    Path corrupt = Files.writeString(dir.resolve("broken.jar"), "this is no archive");

    LibraryReport report =
        transform(
            List.of(declaration("com.acme.ClientTest", Map.of("methods", List.of("reset")))),
            List.of(corrupt, jar));

    assertThat(report.replacements()).hasSize(1);
    assertThat(report.diagnostics())
        .filteredOn(d -> d.rule() == RuleId.GB0306)
        .singleElement()
        .satisfies(d -> assertThat(d.element()).isEqualTo("broken.jar"));
  }

  @Test
  void theCopyIsReproducible() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    List<Declaration> declarations = List.of(declaration("com.acme.ClientTest", Map.of()));

    Path first =
        LibraryTransformer.transform(
                declarations, List.of(jar), List.of(), dir.resolve("a"), Options.defaults())
            .replacements()
            .get(0)
            .copy();
    Path second =
        LibraryTransformer.transform(
                declarations, List.of(jar), List.of(), dir.resolve("b"), Options.defaults())
            .replacements()
            .get(0)
            .copy();

    assertThat(Files.readAllBytes(first)).isEqualTo(Files.readAllBytes(second));
  }

  @Test
  void theCopyOfAJarCarriesTheModificationTimeOfTheJar() throws IOException {
    Path jar = signedJar(Fixtures.compile(dir.resolve("lib"), 17, LIBRARY));
    List<Declaration> declarations =
        List.of(declaration("com.acme.ClientTest", Map.of("methods", List.of("reset"))));
    FileTime first = FileTime.fromMillis(1_000_000_000_000L);
    FileTime second = FileTime.fromMillis(1_100_000_000_000L);
    Files.setLastModifiedTime(jar, first);

    Path copy = transform(declarations, List.of(jar)).replacements().get(0).copy();

    assertThat(Files.getLastModifiedTime(copy)).isEqualTo(first);
    assertThat(Files.getLastModifiedTime(dir.resolve("out/opened/com/acme/sdk/Client.class")))
        .isEqualTo(first);
    assertThat(Files.getLastModifiedTime(dir.resolve("out/original/com/acme/sdk/Client.class")))
        .isEqualTo(first);

    // The same jar, newer: the kept copy follows it, so a build tool sees the change.
    byte[] kept = Files.readAllBytes(copy);
    Files.setLastModifiedTime(jar, second);
    transform(declarations, List.of(jar));

    assertThat(Files.readAllBytes(copy)).isEqualTo(kept);
    assertThat(Files.getLastModifiedTime(copy)).isEqualTo(second);
  }

  @Test
  void theCopyOfAClassDirectoryCarriesTheModificationTimeOfEachFile() throws IOException {
    Path classes = Fixtures.compile(dir.resolve("lib"), 17, LIBRARY);
    List<Declaration> declarations =
        List.of(declaration("com.acme.ClientTest", Map.of("methods", List.of("reset"))));
    FileTime client = FileTime.fromMillis(1_000_000_000_000L);
    FileTime base = FileTime.fromMillis(1_100_000_000_000L);
    Files.setLastModifiedTime(classes.resolve("com/acme/sdk/Client.class"), client);
    Files.setLastModifiedTime(classes.resolve("com/acme/sdk/Base.class"), base);

    Path copy = transform(declarations, List.of(classes)).replacements().get(0).copy();

    assertThat(Files.getLastModifiedTime(copy.resolve("com/acme/sdk/Client.class")))
        .isEqualTo(client);
    assertThat(Files.getLastModifiedTime(copy.resolve("com/acme/sdk/Base.class"))).isEqualTo(base);
    assertThat(Files.getLastModifiedTime(dir.resolve("out/opened/com/acme/sdk/Client.class")))
        .isEqualTo(client);
  }

  @Test
  void aSecondRunDropsWhatIsGoneAndReplacesASymbolicLink() throws IOException {
    Path classes = Fixtures.compile(dir.resolve("lib"), 17, LIBRARY);
    List<Declaration> declarations =
        List.of(declaration("com.acme.ClientTest", Map.of("methods", List.of("reset"))));
    Path copy = transform(declarations, List.of(classes)).replacements().get(0).copy();
    Path elsewhere = Files.writeString(dir.resolve("elsewhere.txt"), "untouched");
    Files.writeString(copy.resolve("stale.txt"), "stale");
    Files.delete(copy.resolve("com/acme/sdk/Base.class"));
    Files.createSymbolicLink(copy.resolve("com/acme/sdk/Base.class"), elsewhere);

    transform(declarations, List.of(classes));

    assertThat(copy.resolve("stale.txt")).doesNotExist();
    assertThat(Files.isSymbolicLink(copy.resolve("com/acme/sdk/Base.class"))).isFalse();
    assertThat(Files.readAllBytes(copy.resolve("com/acme/sdk/Base.class")))
        .isEqualTo(Files.readAllBytes(classes.resolve("com/acme/sdk/Base.class")));
    assertThat(Files.readString(elsewhere)).isEqualTo("untouched");
  }

  private LibraryReport transform(List<Declaration> declarations, List<Path> classpath) {
    return LibraryTransformer.transform(
        declarations, classpath, List.of(), dir.resolve("out"), Options.defaults());
  }

  private static Declaration declaration(String testClass, Map<String, Object> attributes) {
    Map<String, Object> withReason = new HashMap<>(attributes);
    withReason.putIfAbsent("reason", "exercised by the test");
    return new Declaration(
        testClass, "com.acme.sdk.Client", withReason, testClass.replace('.', '/') + ".java", 7);
  }

  /** Packs classes into a jar with a manifest and the files of a jar signature. */
  @Test
  void anEntryNameThatLeavesItsDirectoryIsRefused() {
    Path out = dir.resolve("out");

    assertThat(LibraryTransformer.inside(out, "com/acme/sdk/Client.class"))
        .isEqualTo(out.toAbsolutePath().normalize().resolve("com/acme/sdk/Client.class"));
    for (String escaping : List.of("../escaped.class", "com/../../escaped.class")) {
      Assertions.assertThatThrownBy(() -> LibraryTransformer.inside(out, escaping))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("leaves its directory");
    }
  }

  private Path signedJar(Path classes) throws IOException {
    Path jar = dir.resolve("sdk.jar");
    String manifest =
        "Manifest-Version: 1.0\r\nImplementation-Title: sdk\r\n\r\n"
            + "Name: com/acme/sdk/Client.class\r\nSHA-256-Digest: abc=\r\n\r\n";
    try (OutputStream out = Files.newOutputStream(jar);
        ZipOutputStream zip = new ZipOutputStream(out)) {
      put(zip, "META-INF/MANIFEST.MF", manifest.getBytes(StandardCharsets.UTF_8));
      put(zip, "META-INF/SIGNER.SF", "Signature-Version: 1.0\r\n".getBytes(StandardCharsets.UTF_8));
      put(zip, "META-INF/SIGNER.RSA", new byte[] {1, 2, 3});
      List<Path> files;
      try (Stream<Path> stream = Files.walk(classes)) {
        files = new ArrayList<>(stream.filter(Files::isRegularFile).sorted().toList());
      }
      for (Path file : files) {
        put(zip, classes.relativize(file).toString().replace('\\', '/'), Files.readAllBytes(file));
      }
    }
    return jar;
  }

  private static void put(ZipOutputStream zip, String name, byte[] bytes) throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    zip.write(bytes);
    zip.closeEntry();
  }

  private static Map<String, byte[]> entries(Path jar) throws IOException {
    Map<String, byte[]> result = new LinkedHashMap<>();
    try (ZipFile zip = new ZipFile(jar.toFile())) {
      for (ZipEntry entry : zip.stream().toList()) {
        try (InputStream in = zip.getInputStream(entry)) {
          result.put(entry.getName(), in.readAllBytes());
        }
      }
    }
    return result;
  }

  private static int fieldAccess(ClassReader reader, String name) {
    ClassNode node = new ClassNode();
    reader.accept(node, 0);
    return node.fields.stream().filter(f -> f.name.equals(name)).findFirst().orElseThrow().access;
  }

  private static int methodAccess(ClassReader reader, String name) {
    ClassNode node = new ClassNode();
    reader.accept(node, 0);
    return node.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow().access;
  }

  private static int innerClassAccess(ClassReader reader, String name) {
    ClassNode node = new ClassNode();
    reader.accept(node, 0);
    return node.innerClasses.stream()
        .filter(c -> c.name.equals(name))
        .findFirst()
        .orElseThrow()
        .access;
  }
}
