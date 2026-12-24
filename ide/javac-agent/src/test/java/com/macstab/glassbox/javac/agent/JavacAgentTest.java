/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import static org.assertj.core.api.Assertions.assertThat;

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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the JDK's javac in a JVM of its own, with and without the agent; {@link NbJavacAgentTest}
 * runs the same cases with nb-javac, the compiler of NetBeans.
 */
class JavacAgentTest {

  private static final Pattern ERROR = Pattern.compile("(\\S+\\.java):(\\d+): error:");

  @TempDir Path dir;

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
  void aConstructorPatternMatchesTheErasedParametersOfAGenericConstructor() throws Exception {
    Path library = dir.resolve("library");
    Files.createDirectories(library);
    write(
        "lib/com/acme/sdk/Box.java",
        """
        package com.acme.sdk;
        public class Box<T, N extends Number> {
          private Box(T value, N[] numbers, java.util.List<T> all) {}
        }
        """);
    assertThat(compileSources(false, List.of(dir.resolve("lib")), library, List.of())).isEmpty();
    write(
        "src/test/java/com/acme/BoxTest.java",
        """
        package com.acme;
        import com.acme.sdk.Box;
        import com.macstab.glassbox.api.GlassBoxFor;
        @GlassBoxFor(type = Box.class, constructors = "\\\\(java\\\\.lang\\\\.Object, java\\\\.lang\\\\.Number\\\\[\\\\], java\\\\.util\\\\.List\\\\)")
        class BoxTest {
          Object use() {
            return new Box<String, Integer>("x", new Integer[0], java.util.List.of());
          }
        }
        """);

    assertThat(compile(false, List.of(library))).isNotEmpty();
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

    assertThat(without).contains("ShapeTest.java:3", "ShapeTest.java:4", "Rogue.java:1");
    // Main code and types without unseal keep their errors.
    assertThat(with).containsExactlyInAnyOrder("Rogue.java:1", "ShapeTest.java:9");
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
  void theTreesApiOfCodeCompletionSeesOpenedMembersInTestCodeOnly() throws Exception {
    // NetBeans' code completion offers a member where Trees.isAccessible allows it.
    write(
        "src/main/java/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc { @GlassBox private int state; }
        """);
    write(
        "src/main/java/com/acme/peek/Peek.java",
        "package com.acme.peek; class Peek { Object m(com.acme.Calc c) { return c; } }\n");
    write(
        "src/test/java/com/acme/t/CalcTest.java",
        "package com.acme.t; class CalcTest { Object m(com.acme.Calc c) { return c; } }\n");
    Path probe = Path.of(getClass().getResource("/CompletionProbe.java").toURI());

    String without = probe(false, probe);
    String with = probe(true, probe);

    assertThat(without).contains("CalcTest.java=false", "Peek.java=false");
    assertThat(with).contains("CalcTest.java=true", "Peek.java=false");
  }

  @Test
  void theAgentLoadedTwiceUnderTwoJarNamesWorksAsOnce() throws Exception {
    write(
        "src/main/java/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc { @GlassBox private int state; private int hidden; }
        """);
    write(
        "src/test/java/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest { int use(com.acme.Calc c) { return c.state + c.hidden; } }
        """);
    Path renamed =
        Files.copy(
            Path.of(System.getProperty("glassbox.javacAgent")), dir.resolve("renamed-agent.jar"));
    List<String> sources = new ArrayList<>();
    try (Stream<Path> files = Files.walk(dir.resolve("src"))) {
      files.filter(f -> f.toString().endsWith(".java")).map(Path::toString).forEach(sources::add);
    }
    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    forkedJvmArgs(command);
    command.add("-javaagent:" + System.getProperty("glassbox.javacAgent"));
    command.add("-javaagent:" + renamed);
    compiler(command);
    command.addAll(
        List.of(
            "-proc:none",
            "-d",
            Files.createDirectories(dir.resolve("twice")).toString(),
            "-cp",
            System.getProperty("java.class.path")));
    command.addAll(sources);
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    process.waitFor();

    assertThat(output).doesNotContain("Error", "Exception");
    assertThat(output)
        .contains("CalcTest.java:2: error: hidden has private access")
        .doesNotContain("state has private access");
  }

  @Test
  void aModuleWhoseDependencyWasBuiltWithGlassBoxButDoesNotUseItIsNotOpened() throws Exception {
    // The module has no GlassBox on its classpath: the build compiles its test against the
    // original classes and rejects the accesses, so the editor must keep the errors.
    assertThat(checkout(false))
        .contains("CheckoutTest.java:2: error: state has private access")
        .contains("CheckoutTest.java:2: error: count has private access");
  }

  @Test
  void aModuleWithAPolicyIsOpenedBeforeTheAnnotationIsOnItsClasspath() throws Exception {
    assertThat(checkout(true)).doesNotContain("error");
  }

  /**
   * Compiles a test of the module {@code checkout} against a dependency built with GlassBox, a
   * member and a class annotated, with only that dependency on the classpath.
   */
  private String checkout(boolean policy) throws Exception {
    write(
        "pricing/com/acme/Calc.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc { @GlassBox private int state; }
        """);
    write(
        "pricing/com/acme/Counter.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        @GlassBox(fields = true)
        public class Counter { private int count; }
        """);
    Path pricing = Files.createDirectories(dir.resolve("pricing-out"));
    assertThat(compileSources(false, List.of(dir.resolve("pricing")), pricing, List.of()))
        .isEmpty();
    write(
        "checkout/src/test/java/com/shop/CheckoutTest.java",
        """
        package com.shop;
        class CheckoutTest { int use(com.acme.Calc a, com.acme.Counter b) { return a.state + b.count; } }
        """);
    if (policy) {
      write("checkout/build.gradle.kts", "");
      write("checkout/build/glassbox/policy.json", "{}");
    }
    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    forkedJvmArgs(command);
    command.add("-javaagent:" + System.getProperty("glassbox.javacAgent"));
    compiler(command);
    command.addAll(
        List.of(
            "-proc:none",
            "-d",
            Files.createDirectories(dir.resolve("checkout-out")).toString(),
            "-cp",
            pricing.toString(),
            dir.resolve("checkout/src/test/java/com/shop/CheckoutTest.java").toString()));
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    process.waitFor();
    return output;
  }

  private String probe(boolean agent, Path probe) throws Exception {
    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    forkedJvmArgs(command);
    if (agent) {
      command.add("-javaagent:" + System.getProperty("glassbox.javacAgent"));
    }
    command.add(probe.toString());
    command.add(System.getProperty("java.class.path"));
    try (Stream<Path> files = Files.walk(dir.resolve("src"))) {
      files.filter(f -> f.toString().endsWith(".java")).map(Path::toString).forEach(command::add);
    }
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    process.waitFor();
    return output;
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
      command.add("-javaagent:" + System.getProperty("glassbox.javacAgent"));
    }
    if (removeHooks) {
      // Listed after the GlassBox agent: its premain runs after JavacHook.publish, but before
      // javac's woven classes initialize and fetch the hooks.
      command.add("-javaagent:" + hookRemoverAgent());
    }
    compiler(command);
    command.addAll(
        List.of(
            "-proc:none",
            "-nowarn",
            "-Xmaxerrs",
            "1000",
            "-implicit:none",
            "-d",
            out.toString(),
            "-cp",
            String.join(
                File.pathSeparator,
                Stream.concat(
                        classpath.stream().map(Path::toString),
                        Stream.of(System.getProperty("java.class.path")))
                    .toList())));
    command.addAll(sources);
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    process.waitFor();
    assertThat(output).doesNotContain("Exception", "GlassBox: cannot instrument");
    List<String> errors = new ArrayList<>();
    Matcher matcher = ERROR.matcher(output);
    while (matcher.find()) {
      errors.add(Path.of(matcher.group(1)).getFileName() + ":" + matcher.group(2));
    }
    return errors;
  }

  /** Adds the compiler to run to the command: the JDK's javac, the module {@code jdk.compiler}. */
  void compiler(List<String> command) throws Exception {
    command.add("--module");
    command.add("jdk.compiler/com.sun.tools.javac.Main");
  }

  private void write(String path, String source) throws IOException {
    Path file = dir.resolve(path);
    Files.createDirectories(file.getParent());
    Files.writeString(file, source);
  }

  /**
   * Builds a tiny second agent, compiled on the fly, whose {@code premain} clears the hooks {@link
   * JavacHook#publish} created: the only way to see the woven pass-through fallback without a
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
            .formatted(JavacHook.class.getName()));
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
