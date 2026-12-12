/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Proves with javac that test code compiles against the transformed classes and fails against the
 * original ones, and that the compiled code runs.
 */
class JavacProofTest {

  private static final Map<String, String> MAIN =
      Map.of(
          "com/acme/Service.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox("exercised by the test")
          class Service {
            @GlassBox("exercised by the test") int hits;
            @GlassBox("exercised by the test") private Service(String name) {}
            @GlassBox("exercised by the test") private String greet(String who) { return "hi " + who; }
            @GlassBox("exercised by the test") private static int twice(int x) { return 2 * x; }
            @GlassBox(value = "exercised by the test", visibility = GlassBox.PACKAGE) private int packageOnly = 1;

            @GlassBox(value = "exercised by the test", all = true)
            private static class Key {
              private int id = 7;
              private Key() {}
            }
          }
          """,
          "com/acme/Rate.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox(value = "exercised by the test", constructors = true)
          record Rate(@GlassBox("exercised by the test") String code) {}
          """,
          "com/acme/Level.java",
          """
          package com.acme;

          import com.macstab.glassbox.GlassBox;

          @GlassBox("exercised by the test")
          enum Level {
            LOW;
            @GlassBox("exercised by the test") private int weight() { return 3; }
          }
          """);

  private static final Map<String, String> OTHER_PACKAGE_CLIENT =
      Map.of(
          "com/client/Client.java",
          """
          package com.client;

          import com.acme.*;

          public class Client {
            public static String run() {
              Service service = new Service("x");
              service.hits = 5;
              Service.Key key = new Service.Key();
              return service.greet("bob")
                  + Service.twice(service.hits)
                  + key.id
                  + new Rate("EUR").code
                  + Level.LOW.weight();
            }
          }
          """);

  private static final Map<String, String> PACKAGE_ONLY_FROM_OTHER_PACKAGE =
      Map.of(
          "com/client/PackageOnly.java",
          """
          package com.client;

          public class PackageOnly {
            public static int run() {
              return com.acme.Level.LOW.ordinal();
            }
            static int probe(Object service) {
              return ((com.acme.Service) service).packageOnly;
            }
          }
          """);

  private static final Map<String, String> PACKAGE_ONLY_FROM_SAME_PACKAGE =
      Map.of(
          "com/acme/SamePackage.java",
          """
          package com.acme;

          public class SamePackage {
            public static int run(Service service) {
              return service.packageOnly;
            }
          }
          """);

  static IntStream releases() {
    return Fixtures.releases();
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void testCodeCompilesOnlyAgainstTheTransformedClasses(int release, @TempDir Path dir) {
    Path original = Fixtures.compile(dir.resolve("main"), release, MAIN);
    Path transformed = dir.resolve("transformed");
    assertThat(GlassBoxTransformer.transform(original, transformed, Options.defaults()).hasErrors())
        .isFalse();

    Fixtures.Result againstOriginal =
        Fixtures.tryCompile(
            dir.resolve("client-original"), release, OTHER_PACKAGE_CLIENT, original);
    Fixtures.Result againstTransformed =
        Fixtures.tryCompile(
            dir.resolve("client-transformed"), release, OTHER_PACKAGE_CLIENT, transformed);

    assertThat(againstOriginal.success()).isFalse();
    assertThat(againstOriginal.output())
        .containsAnyOf("not public", "private access", "cannot find symbol");
    assertThat(againstTransformed.success()).as(againstTransformed.output()).isTrue();
    assertThat(Fixtures.call("com.client.Client", "run", transformed, againstTransformed.classes()))
        .isEqualTo("hi bob107EUR3");
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void packageVisibilityIsEnforcedByJavac(int release, @TempDir Path dir) {
    Path original = Fixtures.compile(dir.resolve("main"), release, MAIN);
    Path transformed = dir.resolve("transformed");
    GlassBoxTransformer.transform(original, transformed, Options.defaults());

    Fixtures.Result otherPackage =
        Fixtures.tryCompile(
            dir.resolve("other"), release, PACKAGE_ONLY_FROM_OTHER_PACKAGE, transformed);
    Fixtures.Result samePackageOriginal =
        Fixtures.tryCompile(
            dir.resolve("same-original"), release, PACKAGE_ONLY_FROM_SAME_PACKAGE, original);
    Fixtures.Result samePackageTransformed =
        Fixtures.tryCompile(
            dir.resolve("same-transformed"), release, PACKAGE_ONLY_FROM_SAME_PACKAGE, transformed);

    assertThat(otherPackage.success()).isFalse();
    assertThat(otherPackage.output()).contains("packageOnly");
    assertThat(samePackageOriginal.success()).isFalse();
    assertThat(samePackageTransformed.success()).as(samePackageTransformed.output()).isTrue();
  }

  @ParameterizedTest(name = "--release {0}")
  @MethodSource("releases")
  void reflectionSeesPublicModifiersAtTestRuntime(int release, @TempDir Path dir) throws Exception {
    Path original = Fixtures.compile(dir.resolve("main"), release, MAIN);
    Path transformed = dir.resolve("transformed");
    GlassBoxTransformer.transform(original, transformed, Options.defaults());

    try (URLClassLoader loader =
        new URLClassLoader(new URL[] {transformed.toUri().toURL()}, getClass().getClassLoader())) {
      Class<?> service = loader.loadClass("com.acme.Service");
      assertThat(Modifier.isPublic(service.getModifiers())).isTrue();
      assertThat(Modifier.isPublic(service.getDeclaredMethod("greet", String.class).getModifiers()))
          .isTrue();
      Class<?> key = loader.loadClass("com.acme.Service$Key");
      assertThat(Modifier.isPublic(key.getModifiers())).isTrue();
      assertThat(Modifier.isPublic(key.getDeclaredField("id").getModifiers())).isTrue();
      assertThat(service.getDeclaredField("packageOnly").getModifiers() & Modifier.PRIVATE)
          .isZero();
    }
  }
}
