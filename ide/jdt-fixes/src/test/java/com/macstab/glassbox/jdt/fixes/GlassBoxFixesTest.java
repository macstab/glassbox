/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.dom.ITypeBinding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.Policy;

/**
 * The fixes of the Eclipse compiler IDEs, on units parsed by the Eclipse compiler with bindings.
 */
class GlassBoxFixesTest {

  private static final String CALC =
      """
      package com.acme;
      public class Calc {
        private int state;
        private static int created;
        private Calc(int state) { this.state = state; }
        public Calc() {}
        private int twice(int value) { return 2 * value; }
        private int twice(String value) { return 2; }
        private static String name() { return "calc"; }
        private static class Rate { private Rate() {} }
        private enum Mode { FAST, SAFE }
      }
      """;

  private static final Map<String, String> LIBRARY =
      Map.of(
          "com/acme/sdk/Client.java",
          """
          package com.acme.sdk;
          public class Client {
            private int retries;
            private String url;
            private Client(String url) { this.url = url; }
            public Client() {}
            private void reset() {}
          }
          """);

  private static final Map<String, String> PACKAGE_PRIVATE_LIBRARY =
      Map.of(
          "com/acme/sdk/Client.java",
          """
          package com.acme.sdk;
          class Client {
            private int x;
          }
          """);

  private static final Map<String, String> NESTED_LIBRARY =
      Map.of(
          "com/acme/sdk/Outer.java",
          """
          package com.acme.sdk;
          public class Outer {
            static class Inner {
              private int secret;
            }
          }
          """);

  private static final String SPRING =
      """
      package org.springframework.test.util;
      public abstract class ReflectionTestUtils {
        public static void setField(Object target, String name, Object value) {}
        public static Object getField(Object target, String name) { return null; }
        public static <T> T invokeMethod(Object target, String name, Object... args) { return null; }
      }
      """;

  private static final String WHITEBOX =
      """
      package org.powermock.reflect;
      public class Whitebox {
        public static void setInternalState(Object target, String name, Object value) {}
      }
      """;

  private static final String COMMONS =
      """
      package org.apache.commons.lang3.reflect;
      public class FieldUtils {
        public static void writeField(Object target, String name, Object value, boolean force) {}
      }
      """;

  private static final String ADDER =
      """
      package com.acme;
      public class Adder {
        private int add(int a, int b) { return a + b; }
        private int inc(int a) { return a + 1; }
        private void reset() {}
      }
      """;

  private static final String METHOD_UTILS =
      """
      package org.apache.commons.lang3.reflect;
      public class MethodUtils {
        public static Object invokeMethod(Object target, String name, Object[] args, Class<?>[] types) { return null; }
      }
      """;

  private static final String CONSTRUCTOR_UTILS =
      """
      package org.apache.commons.lang3.reflect;
      public class ConstructorUtils {
        public static <T> T invokeConstructor(Class<T> type, Object... args) { return null; }
      }
      """;

  private static final String TEST = "test/com/acme/CalcTest.java";

  @TempDir Path dir;

  @Test
  void opensAMemberOfTheMainCodeWithGlassBox() {
    Workspace workspace =
        new Workspace(dir)
            .main("com/acme/Calc.java", CALC)
            .test(
                "com/acme/other/CalcTest.java",
                """
                package com.acme.other;
                class CalcTest {
                  int use(com.acme.Calc calc) { return calc.state; }
                }
                """)
            .parse();
    String test = "test/com/acme/other/CalcTest.java";

    List<GlassBoxFixes.Fix> fixes = accessFix(workspace, test, "state;");

    assertThat(fixes)
        .extracting(GlassBoxFixes.Fix::label)
        .containsExactly(
            "Open 'Calc.state' for tests with @GlassBox",
            "Open 'Calc.state' only for CalcTest with @GlassBox");
    String calc = workspace.apply(fixes.get(0)).get("main/com/acme/Calc.java");
    assertThat(calc)
        .contains("import com.macstab.glassbox.GlassBox;")
        .contains("@GlassBox(\"\") private int state;");
    assertThat(workspace.apply(fixes.get(1)).get("main/com/acme/Calc.java"))
        .contains("@GlassBox(value = \"\", testClasses = \"CalcTest\") private int state;");
  }

  @Test
  void opensAPrivateInterfaceMethodOfTheMainCodeWithGlassBox() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Port.java",
                """
                package com.acme;
                public interface Port {
                  private int twice(int value) { return 2 * value; }
                }
                """)
            .test(
                "com/acme/other/PortTest.java",
                """
                package com.acme.other;
                class PortTest {
                  int use(com.acme.Port port) { return port.twice(1); }
                }
                """)
            .parse();
    String test = "test/com/acme/other/PortTest.java";

    List<GlassBoxFixes.Fix> fixes = accessFix(workspace, test, "twice(1)");

    assertThat(fixes)
        .extracting(GlassBoxFixes.Fix::label)
        .containsExactly(
            "Open 'Port.twice()' for tests with @GlassBox",
            "Open 'Port.twice()' only for PortTest with @GlassBox");
    assertThat(workspace.apply(fixes.get(0)).get("main/com/acme/Port.java"))
        .contains("@GlassBox(\"\") private int twice(int value)");
  }

  @Test
  void opensALibraryMemberOnTheFieldItIsReachedThrough() {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                class ClientTest {
                  Client client = new Client();
                  void use() { client.reset(); }
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";

    List<GlassBoxFixes.Fix> fixes = accessFix(workspace, test, "reset();");

    assertThat(fixes)
        .extracting(GlassBoxFixes.Fix::label)
        .containsExactly("Open 'Client.reset()' for this test class with @GlassBoxFor");
    assertThat(workspace.apply(fixes.get(0)).get(test))
        .contains("import com.macstab.glassbox.api.GlassBoxFor;")
        .contains("@GlassBoxFor(methods = \"reset\", reason = \"\") Client client = new Client();");
  }

  @Test
  void opensALibraryMemberOnTheTestClassWhenItIsReachedThroughALocal() {
    assertOpenedOnTheTestClass("void use() { Client c = new Client(); c.reset(); }");
  }

  @Test
  void opensALibraryMemberOnTheTestClassWhenItIsReachedThroughAParameter() {
    assertOpenedOnTheTestClass("void use(Client c) { c.reset(); }");
  }

  /** The agent reads {@code @GlassBoxFor} from fields and the test class only, not from locals. */
  private void assertOpenedOnTheTestClass(String method) {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                "package com.acme;\nimport com.acme.sdk.Client;\nclass ClientTest {\n  "
                    + method
                    + "\n}\n")
            .parse();
    String test = "test/com/acme/ClientTest.java";

    List<GlassBoxFixes.Fix> fixes = accessFix(workspace, test, "reset();");

    assertThat(fixes).hasSize(1);
    assertThat(workspace.apply(fixes.get(0)).get(test))
        .contains(
            "@GlassBoxFor(type = Client.class, methods = \"reset\", reason = \"\")\nclass ClientTest")
        .doesNotContain("@GlassBoxFor(methods");
  }

  @Test
  void aNewDeclarationNamesTheEmptyReasonForTheCaret() {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                class ClientTest {
                  Client client = new Client();
                  void use() { client.reset(); }
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";

    GlassBoxFixes.Fix fix = accessFix(workspace, test, "reset();").get(0);
    String result = workspace.apply(fix).get(test);

    // Between the quotes of reason = "": the author types the reason right away.
    assertThat(fix.placeholders()).containsExactly(result.indexOf("reason = \"\"") + 10);
  }

  @Test
  void declaresOnlyTheReasonForALibraryMemberThatLooksLikeASecret() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "com/acme/sdk/Vault.java",
                    """
                    package com.acme.sdk;
                    public class Vault {
                      private String apiToken;
                      private char[] key;
                      private int size;
                    }
                    """))
            .test(
                "com/acme/VaultTest.java",
                """
                package com.acme;
                import com.acme.sdk.Vault;
                class VaultTest {
                  Vault vault = new Vault();
                  Object token() { return vault.apiToken; }
                  Object key() { return vault.key; }
                  int size() { return vault.size; }
                }
                """)
            .parse();
    String test = "test/com/acme/VaultTest.java";

    String token = workspace.apply(accessFix(workspace, test, "apiToken;").get(0)).get(test);
    String key = workspace.apply(accessFix(workspace, test, "key;").get(0)).get(test);
    String size = workspace.apply(accessFix(workspace, test, "size;").get(0)).get(test);

    assertThat(token).contains("@GlassBoxFor(fields = \"apiToken\", reason = \"\")");
    assertThat(key).contains("fields = \"key\", reason = \"\")");
    assertThat(size).contains("@GlassBoxFor(fields = \"size\", reason = \"\") Vault vault");
    assertThat(token + key + size).doesNotContain("Risk").doesNotContain("risk");
  }

  @Test
  void extendsAnExistingDeclarationAndDeclaresConstructorsOnTheClass() {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(methods = "reset", reason = "retries") Client client = new Client();
                  void use() { client.reset(); int r = client.retries; }
                  Object create() { return new Client("x"); }
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";

    String extended = workspace.apply(accessFix(workspace, test, "retries;").get(0)).get(test);
    String constructor =
        workspace.apply(accessFix(workspace, test, "Client(\"x\")").get(0)).get(test);

    assertThat(extended)
        .contains("@GlassBoxFor(methods = \"reset\", fields = \"retries\", reason = \"retries\")");
    assertThat(constructor)
        .contains(
            "@GlassBoxFor(type = Client.class, constructors = \"\\\\(java\\\\.lang\\\\.String\\\\)\", reason = \"\")\nclass ClientTest");
  }

  @Test
  void offersNothingForJdkClassesAndMainCode() {
    Workspace workspace =
        new Workspace(dir)
            .main("com/acme/Calc.java", CALC)
            .main(
                "com/acme/Main.java",
                "package com.acme; class Main { int use(Calc calc) { return calc.state; } }")
            .test(
                "com/acme/JdkTest.java",
                "package com.acme; class JdkTest { Object use(String s) { return s.value; } }")
            .parse();

    assertThat(accessFix(workspace, "test/com/acme/JdkTest.java", "value")).isEmpty();
  }

  @Test
  void opensAFieldOfAParameterizedTypeAndAGenericMethodWithGlassBox() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Box.java",
                """
                package com.acme;
                public class Box<T> {
                  private T secret;
                  private <U> U identity(U value) { return value; }
                }
                """)
            .test(
                "com/acme/other/BoxTest.java",
                """
                package com.acme.other;
                import com.acme.Box;
                class BoxTest {
                  Object field(Box<String> b) { return b.secret; }
                  Object call(Box<String> b) { return b.identity("x"); }
                }
                """)
            .parse();
    String test = "test/com/acme/other/BoxTest.java";

    // b.secret resolves to a field binding parameterized to String, and b.identity("x") to a
    // method binding with U inferred to String; findDeclaringNode needs the generic declaration.
    List<GlassBoxFixes.Fix> fieldFix = accessFix(workspace, test, "secret;");
    List<GlassBoxFixes.Fix> methodFix = accessFix(workspace, test, "identity(\"x\")");

    assertThat(fieldFix)
        .extracting(GlassBoxFixes.Fix::label)
        .startsWith("Open 'Box.secret' for tests with @GlassBox");
    assertThat(workspace.apply(fieldFix.get(0)).get("main/com/acme/Box.java"))
        .contains("@GlassBox(\"\") private T secret;");
    assertThat(methodFix)
        .extracting(GlassBoxFixes.Fix::label)
        .startsWith("Open 'Box.identity()' for tests with @GlassBox");
    assertThat(workspace.apply(methodFix.get(0)).get("main/com/acme/Box.java"))
        .contains("@GlassBox(\"\") private <U> U identity(U value)");
  }

  @Test
  void rewritesSpringReflectionTestUtils() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              int test(Calc calc) {
                ReflectionTestUtils.setField(calc, "state", 3);
                return (int) ReflectionTestUtils.getField(calc, "state");
              }
            }
            """);

    Map<String, String> result = rewrite(workspace, "setField");

    assertThat(result.get("test/com/acme/CalcTest.java")).contains("calc.state = 3;");
    assertThat(result.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private int state;");
  }

  @Test
  void rewritesGetFieldAndDropsTheCast() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              int test(Calc calc) {
                return (int) ReflectionTestUtils.getField(calc, "state");
              }
            }
            """);

    String test = rewrite(workspace, "getField").get("test/com/acme/CalcTest.java");

    assertThat(test).contains("return calc.state;").doesNotContain("ReflectionTestUtils");
  }

  @Test
  void rewritesStaticMethodsWhiteboxAndCommons() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.apache.commons.lang3.reflect.FieldUtils;
            import org.powermock.reflect.Whitebox;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              String test(Calc calc) throws Exception {
                Whitebox.setInternalState(calc, "state", 9);
                FieldUtils.writeField(calc, "state", 5, true);
                return ReflectionTestUtils.invokeMethod(Calc.class, "name");
              }
            }
            """);

    assertThat(rewrite(workspace, "setInternalState").get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 9;");
    assertThat(rewrite(workspace, "writeField").get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 5;");
    assertThat(rewrite(workspace, "invokeMethod").get("test/com/acme/CalcTest.java"))
        .contains("return Calc.name();");
  }

  @Test
  void aFrameworkVarargsArrayLiteralPassesItsElements() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              Object test(Adder adder) {
                return ReflectionTestUtils.invokeMethod(adder, "add", new Object[] {1, 2});
              }
              Object one(Adder adder) {
                return ReflectionTestUtils.invokeMethod(adder, "inc", new Object[] {3});
              }
            }
            """);

    assertThat(rewrite(workspace, "invokeMethod(adder, \"add\"").get("test/com/acme/CalcTest.java"))
        .contains("return adder.add(1, 2);");
    assertThat(rewrite(workspace, "invokeMethod(adder, \"inc\"").get("test/com/acme/CalcTest.java"))
        .contains("return adder.inc(3);");
  }

  @Test
  void aConstructorUtilsArrayLiteralPassesItsElements() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.apache.commons.lang3.reflect.ConstructorUtils;
            class CalcTest {
              Calc test() throws Exception {
                return ConstructorUtils.invokeConstructor(Calc.class, new Object[] {7});
              }
            }
            """);

    assertThat(rewrite(workspace, "invokeConstructor").get("test/com/acme/CalcTest.java"))
        .contains("return new Calc(7);");
  }

  @Test
  void aFrameworkArrayThatIsNotALiteralIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              Object test(Adder adder, Object[] args) {
                return ReflectionTestUtils.invokeMethod(adder, "inc", args);
              }
            }
            """);

    assertThat(noRewrite(workspace, "invokeMethod")).isEmpty();
  }

  @Test
  void aCommonsOverloadWithParameterTypesIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.apache.commons.lang3.reflect.MethodUtils;
            class CalcTest {
              Object test(Adder adder) throws Exception {
                return MethodUtils.invokeMethod(
                    adder, "add", new Object[] {1, 2}, new Class<?>[] {int.class, int.class});
              }
            }
            """);

    assertThat(noRewrite(workspace, "invokeMethod")).isEmpty();
  }

  @Test
  void aJdkInvokeWithAnArrayLiteralPassesItsElements() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Method;
            class CalcTest {
              Object test(Adder adder) throws Exception {
                Method method = Adder.class.getDeclaredMethod("inc", int.class);
                method.setAccessible(true);
                return method.invoke(adder, new Object[] {3});
              }
            }
            """);

    assertThat(rewrite(workspace, "getDeclaredMethod").get("test/com/acme/CalcTest.java"))
        .contains("return adder.inc(3);");
  }

  @Test
  void rewritesTheJdkFieldPattern() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              int test(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                field.setInt(calc, 4);
                return (int) field.get(calc);
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test)
        .contains("calc.state = 4;")
        .contains("return calc.state;")
        .doesNotContain("Field field")
        .doesNotContain("setAccessible")
        .doesNotContain("import java.lang.reflect.Field;");
  }

  @Test
  void aFinalFieldIsNotRewrittenToAnAssignment() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Frozen.java",
                "package com.acme;\npublic class Frozen { private final int limit = 1; }\n")
            .test(
                "com/acme/FrozenTest.java",
                """
                package com.acme;
                import java.lang.reflect.Field;
                class FrozenTest {
                  void test(Frozen frozen) throws Exception {
                    Field field = Frozen.class.getDeclaredField("limit");
                    field.setAccessible(true);
                    field.setInt(frozen, 4);
                  }
                }
                """)
            .parse();
    String path = "test/com/acme/FrozenTest.java";

    assertThat(
            GlassBoxFixes.forReflection(
                workspace.unit(path),
                workspace.source(path),
                workspace.offset(path, "getDeclaredField"),
                workspace))
        .isEmpty();
  }

  @Test
  void rewritesTheJdkMethodAndConstructorPatterns() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Constructor;
            import java.lang.reflect.Method;
            class CalcTest {
              Object test(Calc calc) throws Exception {
                Method method = Calc.class.getDeclaredMethod("twice", int.class);
                method.setAccessible(true);
                return method.invoke(calc, 21);
              }
              Calc create() throws Exception {
                Constructor<Calc> constructor = Calc.class.getDeclaredConstructor(int.class);
                constructor.setAccessible(true);
                return constructor.newInstance(1);
              }
            }
            """);

    Map<String, String> method = rewrite(workspace, "getDeclaredMethod");
    Map<String, String> constructor = rewrite(workspace, "getDeclaredConstructor");

    assertThat(method.get("test/com/acme/CalcTest.java")).contains("return calc.twice(21);");
    assertThat(method.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private int twice(int value)");
    assertThat(constructor.get("test/com/acme/CalcTest.java")).contains("return new Calc(1);");
    assertThat(constructor.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") private Calc(int state)");
  }

  @Test
  void rewritesPrivateNestedClassesAndEnums() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            class CalcTest {
              Object rate() throws Exception {
                Class<?> type = Class.forName("com.acme.Calc$Rate");
                return type.getDeclaredConstructor().newInstance();
              }
              Object[] modes() throws Exception {
                Class<?> type = Class.forName("com.acme.Calc$Mode");
                return type.getEnumConstants();
              }
            }
            """);

    Map<String, String> rate = rewrite(workspace, "Calc$Rate");
    Map<String, String> modes = rewrite(workspace, "Calc$Mode");

    assertThat(rate.get("test/com/acme/CalcTest.java")).contains("return new Calc.Rate();");
    assertThat(rate.get("main/com/acme/Calc.java"))
        .contains(
            "@GlassBox(\"\")\n  private static class Rate { @GlassBox(\"\") private Rate() {} }");
    assertThat(modes.get("test/com/acme/CalcTest.java")).contains("return Calc.Mode.values();");
    assertThat(modes.get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\")\n  private enum Mode");
  }

  @Test
  void unwrapsATryThatOnlyCaughtReflectionExceptions() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  field.set(calc, 2);
                } catch (NoSuchFieldException | IllegalAccessException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test).contains("calc.state = 2;").doesNotContain("try").doesNotContain("catch");
  }

  @Test
  void aVoidMethodCalledAsAStatementIsRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void test(Adder adder) {
                ReflectionTestUtils.invokeMethod(adder, "reset");
              }
            }
            """);

    assertThat(rewrite(workspace, "invokeMethod").get("test/com/acme/CalcTest.java"))
        .contains("adder.reset();");
  }

  @Test
  void theResultOfAVoidMethodIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Method;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              Object viaFramework(Adder adder) {
                Object result = ReflectionTestUtils.invokeMethod(adder, "reset");
                return result;
              }
              Object viaJdk(Adder adder) throws Exception {
                Method method = Adder.class.getDeclaredMethod("reset");
                method.setAccessible(true);
                Object result = method.invoke(adder);
                return result;
              }
            }
            """);

    assertThat(noRewrite(workspace, "ReflectionTestUtils.invokeMethod")).isEmpty();
    assertThat(noRewrite(workspace, "getDeclaredMethod")).isEmpty();
  }

  @Test
  void aTryStaysWhenAHelperInItStillThrowsTheCaughtException() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void helper() throws ReflectiveOperationException {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  helper();
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test).contains("calc.state = 2;").contains("helper();").contains("catch (");
  }

  @Test
  void aTryStaysWhenAnArgumentOfTheRewrittenCallStillThrowsTheCaughtException() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              int helper() throws ReflectiveOperationException { return 3; }
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  field.set(calc, helper());
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test).contains("calc.state = helper();").contains("catch (");
  }

  @Test
  void aTryWhoseMultiCatchIsOnlyPartlyThrownIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void helper() throws NoSuchFieldException {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  helper();
                  field.set(calc, 2);
                } catch (NoSuchFieldException | IllegalAccessException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
  }

  @Test
  void aTryStaysWhenAGenericThrowsIsGivenTheCaughtType() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              <E extends Exception> void helper() throws E {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  this.<NoSuchFieldException>helper();
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test).contains("calc.state = 2;").contains("catch (");
  }

  @Test
  void aTryIsUnwrappedWhenAGenericThrowsIsInferredUnchecked() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              <E extends Exception> void helper() throws E {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  helper();
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test).contains("calc.state = 2;").doesNotContain("catch (");
  }

  @Test
  void aTryIsUnwrappedWhenTheHelperIsCaughtInsideIt() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void helper() throws ReflectiveOperationException {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  try {
                    helper();
                  } catch (ReflectiveOperationException ignored) {
                    throw new AssertionError("no");
                  }
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test)
        .contains("calc.state = 2;")
        .doesNotContain("catch (ReflectiveOperationException e)");
  }

  @Test
  void aTryIsUnwrappedWhenOnlyTheALambdaBodyStillThrowsTheCaughtException() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            import java.util.concurrent.Callable;
            class CalcTest {
              void helper() throws ReflectiveOperationException {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  Callable<Object> task = () -> { helper(); return null; };
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test)
        .contains("calc.state = 2;")
        .doesNotContain("catch (ReflectiveOperationException e)");
  }

  @Test
  void aTryIsUnwrappedWhenOnlyTheAnAnonymousClassBodyStillThrowsTheCaughtException() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            import java.util.concurrent.Callable;
            class CalcTest {
              void helper() throws ReflectiveOperationException {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  Callable<Object> task =
                      new Callable<Object>() {
                        public Object call() throws Exception { helper(); return null; }
                      };
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test)
        .contains("calc.state = 2;")
        .doesNotContain("catch (ReflectiveOperationException e)");
  }

  @Test
  void aTryIsUnwrappedWhenOnlyTheALocalClassBodyStillThrowsTheCaughtException() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            import java.util.concurrent.Callable;
            class CalcTest {
              void helper() throws ReflectiveOperationException {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  class Task { void run() throws ReflectiveOperationException { helper(); } }
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test)
        .contains("calc.state = 2;")
        .doesNotContain("catch (ReflectiveOperationException e)");
  }

  @Test
  void aFieldHandleThatIsReadAsAnAnnotationIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              Object test() throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                return field.getAnnotation(Deprecated.class);
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
    assertThat(noRewrite(workspace, "getAnnotation")).isEmpty();
  }

  @Test
  void aTryWhoseCatchInspectsTheExceptionIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.InvocationTargetException;
            import java.lang.reflect.Method;
            class CalcTest {
              void test(Calc calc) throws Exception {
                Method method = Calc.class.getDeclaredMethod("twice", int.class);
                method.setAccessible(true);
                try {
                  method.invoke(calc, -1);
                  throw new AssertionError("no exception");
                } catch (InvocationTargetException e) {
                  System.out.println(e.getCause());
                }
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredMethod")).isEmpty();
  }

  @Test
  void unwrapsATryAroundTheUsesOfAHandleDeclaredOutsideIt() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void test(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                try {
                  field.set(calc, 2);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java");

    assertThat(test).contains("calc.state = 2;").doesNotContain("try").doesNotContain("catch");
  }

  @Test
  void twoSiblingTriesThatDeclareTheSameLocalAreNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void log(Exception e) {}
              void test(Calc calc, boolean flag) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                try {
                  int value = (int) field.get(calc);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                }
                try {
                  int value = (int) field.get(calc);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                }

              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
  }

  @Test
  void aLocalOfANestedBlockAfterTheTryBlocksTheUnwrap() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void log(Exception e) {}
              void test(Calc calc, boolean flag) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                try {
                  int value = (int) field.get(calc);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                }
                if (flag) {
                  int value = 3;
                }

              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
  }

  @Test
  void aCatchThatLogsInAnOuterTryBlocksTheRewrite() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void log(Exception e) {}
              void test(Calc calc, boolean flag) throws Exception {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  try {
                    field.set(calc, 2);
                  } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                  }
                } catch (NoSuchFieldException e) {
                  log(e);
                }
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
  }

  @Test
  void nestedTriesThatCouldBothBeUnwrappedAreNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void log(Exception e) {}
              void test(Calc calc, boolean flag) throws Exception {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  try {
                    field.set(calc, 2);
                  } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                  }
                } catch (NoSuchFieldException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
  }

  @Test
  void aTryWithoutBracesIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void log(Exception e) {}
              void test(Calc calc, boolean flag) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                if (flag)
                  try {
                    field.set(calc, 2);
                  } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                  }
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
  }

  @Test
  void aTryWithAFinallyIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void log(Exception e) {}
              void test(Calc calc, boolean flag) throws Exception {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
                try {
                  field.set(calc, 2);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                } finally {
                  log(null);
                }
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
  }

  @Test
  void aTryIsKeptWhenAHoistedLocalClashesWithALaterOne() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  int value = (int) field.get(calc);
                } catch (NoSuchFieldException | IllegalAccessException e) {
                  throw new AssertionError(e);
                }
                int value = 3;
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField")).isEmpty();
  }

  @Test
  void opensLibraryTargetsOfReflectionWithGlassBoxFor() {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test("org/springframework/test/util/ReflectionTestUtils.java", SPRING)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import org.springframework.test.util.ReflectionTestUtils;
                class ClientTest {
                  Client client = new Client();
                  void test() {
                    ReflectionTestUtils.setField(client, "retries", 3);
                  }
                }
                """)
            .parse("com.acme.sdk.Client");
    String test = "test/com/acme/ClientTest.java";

    String result = workspace.apply(workspace(workspace, test, "setField")).get(test);

    assertThat(result)
        .contains("client.retries = 3;")
        .contains(
            "@GlassBoxFor(fields = \"retries\", reason = \"\") Client client = new Client();");
  }

  @Test
  void mergesTheMemberAndItsPackagePrivateLibraryClassIntoOneGlassBoxForDeclaration() {
    Workspace workspace =
        new Workspace(dir)
            .library(PACKAGE_PRIVATE_LIBRARY)
            .test("org/springframework/test/util/ReflectionTestUtils.java", SPRING)
            .test(
                "com/acme/sdk/ClientTest.java",
                """
                package com.acme.sdk;
                import org.springframework.test.util.ReflectionTestUtils;
                class ClientTest {
                  Client client = new Client();
                  void test() {
                    ReflectionTestUtils.setField(client, "x", 1);
                  }
                }
                """)
            .parse("com.acme.sdk.Client");
    String test = "test/com/acme/sdk/ClientTest.java";

    // The reflective target is the field "x" and, since Client itself is package-private, the
    // class around it too: both must land in one declaration, not two competing ones.
    String result = workspace.apply(workspace(workspace, test, "setField")).get(test);

    assertThat(result).contains("client.x = 1;").containsOnlyOnce("@GlassBoxFor");
    assertThat(result)
        .contains("@GlassBoxFor(fields = \"x\", reason = \"\") Client client = new Client();");
  }

  @Test
  void mergesTwoMainCodeTargetsOfTheSameFileEvenWhenTheProjectReparsesEachSession() {
    // Rate (owner Calc) and its constructor (owner Rate) are two different owners in one file;
    // a project that hands out a fresh unit per sessionFor call (like JavaModelProject) must not
    // end up with two competing Changes for Calc.java, which would lose one of the two edits.
    Workspace workspace =
        reflection(
                """
                package com.acme;
                class CalcTest {
                  Object rate() throws Exception {
                    Class<?> type = Class.forName("com.acme.Calc$Rate");
                    return type.getDeclaredConstructor().newInstance();
                  }
                }
                """)
            .freshSessions();
    String test = "test/com/acme/CalcTest.java";

    GlassBoxFixes.Fix fix = workspace(workspace, test, "Calc$Rate");
    List<GlassBoxFixes.Change> calcChanges =
        fix.changes().stream()
            .filter(c -> "main/com/acme/Calc.java".equals(workspace.pathOf(c.unit())))
            .toList();
    Map<String, String> result = workspace.apply(fix);

    assertThat(calcChanges).as("one merged Change for Calc.java, not one per target").hasSize(1);
    assertThat(result.get("main/com/acme/Calc.java"))
        .contains(
            "@GlassBox(\"\")\n  private static class Rate { @GlassBox(\"\") private Rate() {} }");
  }

  @Test
  void opensANestedNonPublicLibraryClassAndItsMemberWithSeparateDeclarations() {
    Workspace workspace =
        new Workspace(dir)
            .library(NESTED_LIBRARY)
            .test(
                "com/acme/sdk/OuterTest.java",
                """
                package com.acme.sdk;
                import java.lang.reflect.Field;
                class OuterTest {
                  int test() throws Exception {
                    Outer.Inner inner = new Outer.Inner();
                    Field field = Outer.Inner.class.getDeclaredField("secret");
                    field.setAccessible(true);
                    return field.getInt(inner);
                  }
                }
                """)
            .parse("com.acme.sdk.Outer$Inner");
    String test = "test/com/acme/sdk/OuterTest.java";

    // The field's owner (Inner) and the nested class's owner (Outer) differ, so this needs two
    // declarations; grouping by owner must not merge them nor lose either one.
    String result = workspace.apply(workspace(workspace, test, "getDeclaredField")).get(test);

    assertThat(result)
        .contains("return inner.secret;")
        .contains("@GlassBoxFor(type = Outer.Inner.class, fields = \"secret\", reason = \"\")")
        .contains("@GlassBoxFor(type = Outer.class, types = \"Inner\", reason = \"\")");
  }

  @Test
  void opensWithEmptyPlaceholdersForWhatThePolicyRequiresInsteadOfASuggestedReason() {
    Workspace workspace =
        new Workspace(dir)
            .policy(Policy.builder().requiredAttributes(List.of("value", "until")).build())
            .main("com/acme/Calc.java", CALC)
            .test("com/acme/CalcTest.java", USES_STATE)
            .parse();
    String test = "test/com/acme/CalcTest.java";

    List<GlassBoxFixes.Fix> fixes = accessFix(workspace, test, "state;");

    assertThat(workspace.apply(fixes.get(0)).get("main/com/acme/Calc.java"))
        .contains("@GlassBox(value = \"\", until = \"\") private int state;");
    assertThat(workspace.apply(fixes.get(1)).get("main/com/acme/Calc.java"))
        .contains(
            "@GlassBox(value = \"\", testClasses = \"CalcTest\", until = \"\") private int state;");
  }

  @Test
  void acceptsAFrameworkConflictOfTheElementOrItsClass() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "org/springframework/stereotype/Service.java",
                "package org.springframework.stereotype; public @interface Service {}")
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                @org.springframework.stereotype.Service
                public class Calc {
                  private int state;
                }
                """)
            .test("com/acme/CalcTest.java", USES_STATE)
            .parse();

    String calc =
        workspace
            .apply(accessFix(workspace, "test/com/acme/CalcTest.java", "state;").get(0))
            .get("main/com/acme/Calc.java");

    assertThat(calc)
        .contains("@GlassBox(value = \"\", accept = GlassBox.FRAMEWORK) private int state;");
  }

  @Test
  void neverAcceptsAnOverrideOnItsOwn() {
    // A subclass of the project takes over the method and calls dispatch to it; a final method
    // cannot be accepted at all: the IDE leaves both to the build and the author's deliberate
    // accept.
    String calc =
        """
        package com.acme;
        public class Calc {
          private int twice(int value) { return 2 * value; }
          final int thrice(int value) { return 3 * value; }
          int quadruple(int value) { return twice(twice(value)); }
        }
        class FastCalc extends Calc {
          int twice(int value) { return value << 1; }
        }
        """;
    Workspace workspace =
        new Workspace(dir)
            .main("com/acme/Calc.java", calc)
            .test(
                "com/acme/other/CalcTest.java",
                """
                package com.acme.other;
                class CalcTest {
                  int use(com.acme.Calc calc) { return calc.twice(1) + calc.thrice(1); }
                }
                """)
            .parse();

    for (String marker : List.of("twice(1)", "thrice(1)")) {
      assertThat(
              workspace
                  .apply(accessFix(workspace, "test/com/acme/other/CalcTest.java", marker).get(0))
                  .get("main/com/acme/Calc.java"))
          .doesNotContain("accept")
          .contains("@GlassBox(\"\") ");
    }
  }

  @Test
  void aLibraryDeclarationAcceptsAFrameworkConflictWithAReasonToFill() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "org/springframework/stereotype/Service.java",
                    """
                    package org.springframework.stereotype;
                    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                    public @interface Service {}
                    """,
                    "com/acme/sdk/Client.java",
                    """
                    package com.acme.sdk;
                    @org.springframework.stereotype.Service
                    public class Client {
                      private void reset() {}
                    }
                    """))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                class ClientTest {
                  Client client = new Client();
                  void use() { client.reset(); }
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";

    String result = workspace.apply(accessFix(workspace, test, "reset();").get(0)).get(test);

    assertThat(result)
        .contains("import com.macstab.glassbox.api.Conflict;")
        .contains(
            "@GlassBoxFor(methods = \"reset\", reason = \"\", accept = Conflict.FRAMEWORK) Client client");
  }

  @Test
  void aLibraryDeclarationGetsAReasonToFillWhenThePolicyRequiresOne() {
    Workspace workspace =
        new Workspace(dir)
            .policy(Policy.builder().requiredAttributes(List.of("value", "until")).build())
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                class ClientTest {
                  Client client = new Client();
                  void use() { client.reset(); }
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";

    String result = workspace.apply(accessFix(workspace, test, "reset();").get(0)).get(test);

    // until is not supported by @GlassBoxFor.
    assertThat(result).contains("@GlassBoxFor(methods = \"reset\", reason = \"\") Client client");
  }

  @Test
  void addsTheMissingReasonOfAGlassBoxForAndNothingWhenNothingIsMissing() {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.Conflict;
                import com.macstab.glassbox.api.GlassBoxFor;
                @GlassBoxFor(type = Client.class, accept = Conflict.FRAMEWORK)
                class ClientTest {
                  @GlassBoxFor(reason = "why", accept = Conflict.FRAMEWORK) Client client;
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";
    Policy strict = Policy.builder().requiredAttributes(List.of("value", "until")).build();

    List<GlassBoxFixes.Fix> missing =
        GlassBoxFixes.forMissingAttributes(
            workspace.unit(test), workspace.offset(test, "@GlassBoxFor(type"), strict);
    List<GlassBoxFixes.Fix> complete =
        GlassBoxFixes.forMissingAttributes(
            workspace.unit(test), workspace.offset(test, "@GlassBoxFor(reason"), strict);

    assertThat(workspace.apply(missing.get(0)).get(test))
        .contains("@GlassBoxFor(type = Client.class, accept = Conflict.FRAMEWORK, reason = \"\")");
    assertThat(missing.get(0).placeholders()).hasSize(1);
    assertThat(complete).isEmpty();
  }

  @Test
  void aPolicyRequiringUntilAddsNoUntilToAGlassBoxForButStillToAGlassBox() {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.GlassBox;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(type = Client.class) Client client;
                  @GlassBox("why") int state;
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";
    Policy untilOnly = Policy.builder().requiredAttributes(List.of("until")).build();

    GlassBoxFixes.Fix forFix =
        GlassBoxFixes.forMissingAttributes(
                workspace.unit(test), workspace.offset(test, "@GlassBoxFor"), untilOnly)
            .get(0);
    GlassBoxFixes.Fix boxFix =
        GlassBoxFixes.forMissingAttributes(
                workspace.unit(test), workspace.offset(test, "@GlassBox(\"why"), untilOnly)
            .get(0);

    assertThat(workspace.apply(forFix).get(test))
        .contains("@GlassBoxFor(type = Client.class, reason = \"\")")
        .doesNotContain("until");
    assertThat(workspace.apply(boxFix).get(test)).contains("until = \"\"");
  }

  @Test
  void addsAnAuditToAnOpenedElementWithTheCaretInTheTicket() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Calc {
                  @GlassBox("why") private int state;
                  @GlassBox(accept = {GlassBox.OVERRIDE}, value = "x") private void step() { state++; }
                  private int plain;
                }
                """)
            .parse();
    String main = "main/com/acme/Calc.java";

    GlassBoxFixes.Fix fix =
        GlassBoxFixes.forAudit(
                workspace.unit(main),
                workspace.source(main),
                workspace.offset(main, "@GlassBox(\"why"))
            .get(0);
    String result = workspace.apply(fix).get(main);

    assertThat(fix.label()).isEqualTo("Add @GlassBoxAudit");
    assertThat(result)
        .contains("import com.macstab.glassbox.GlassBoxAudit;")
        .contains(
            "@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"\") @GlassBox(\"why\") private int state;");
    assertThat(fix.placeholders()).containsExactly(result.indexOf("ticket = \"\"") + 10);
    // Also on a method whose annotation has braces, and from its name.
    assertThat(
            GlassBoxFixes.forAudit(
                workspace.unit(main), workspace.source(main), workspace.offset(main, "step()")))
        .hasSize(1);
  }

  @Test
  void offersNoAuditWhereItDoesNotApply() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Calc {
                  @com.macstab.glassbox.GlassBoxAudit(risk = 2) @GlassBox("why") private int audited;
                  private int plain;
                  @GlassBox("why") private void step() { int inBody = 1; }
                }
                """)
            .parse();
    String main = "main/com/acme/Calc.java";

    // Not opened, audited already, and inside the body of an opened method.
    assertThat(
            GlassBoxFixes.forAudit(
                workspace.unit(main), workspace.source(main), workspace.offset(main, "plain")))
        .isEmpty();
    assertThat(
            GlassBoxFixes.forAudit(
                workspace.unit(main), workspace.source(main), workspace.offset(main, "audited")))
        .isEmpty();
    assertThat(
            GlassBoxFixes.forAudit(
                workspace.unit(main), workspace.source(main), workspace.offset(main, "inBody")))
        .isEmpty();
  }

  @Test
  void theMissingAttributesFixNamesWhereThePlaceholdersAre() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                class Calc { @GlassBox("why") private int state; }
                """)
            .parse();
    String main = "main/com/acme/Calc.java";

    GlassBoxFixes.Fix fix =
        GlassBoxFixes.forMissingAttributes(
                workspace.unit(main),
                workspace.offset(main, "@GlassBox"),
                Policy.builder().requiredAttributes(List.of("until")).build())
            .get(0);
    String result = workspace.apply(fix).get(main);

    assertThat(result).contains("@GlassBox(value = \"why\", until = \"\") private int state;");
    assertThat(fix.placeholders()).containsExactly(result.indexOf("until = \"\"") + 9);
    assertThat(
            GlassBoxFixes.forMissingAttributes(
                workspace.unit(main), workspace.offset(main, "@GlassBox"), Policy.defaults()))
        .isEmpty();
  }

  private static final String USES_STATE =
      """
      package com.acme;
      class CalcTest {
        int use(Calc calc) { return calc.state; }
      }
      """;

  private Workspace reflection(String test) {
    return new Workspace(dir)
        .main("com/acme/Calc.java", CALC)
        .main("com/acme/Adder.java", ADDER)
        .test("org/apache/commons/lang3/reflect/MethodUtils.java", METHOD_UTILS)
        .test("org/apache/commons/lang3/reflect/ConstructorUtils.java", CONSTRUCTOR_UTILS)
        .test("org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .test("org/powermock/reflect/Whitebox.java", WHITEBOX)
        .test("org/apache/commons/lang3/reflect/FieldUtils.java", COMMONS)
        .test("com/acme/CalcTest.java", test)
        .parse();
  }

  @Test
  void acceptsAFrameworkConflictOfTheMemberItself() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "org/springframework/stereotype/Service.java",
                "package org.springframework.stereotype; public @interface Service {}")
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                public class Calc {
                  @org.springframework.stereotype.Service private int state;
                }
                """)
            .test("com/acme/CalcTest.java", USES_STATE)
            .parse();

    String calc =
        workspace
            .apply(accessFix(workspace, "test/com/acme/CalcTest.java", "state;").get(0))
            .get("main/com/acme/Calc.java");

    assertThat(calc)
        .contains(
            "@GlassBox(value = \"\", accept = GlassBox.FRAMEWORK)"
                + " @org.springframework.stereotype.Service private int state;");
  }

  @Test
  void addsAFrameworkConflictAndAReasonToADeclarationThatAcceptsOthers() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "org/springframework/stereotype/Service.java",
                    """
                    package org.springframework.stereotype;
                    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                    public @interface Service {}
                    """,
                    "com/acme/sdk/Client.java",
                    """
                    package com.acme.sdk;
                    @org.springframework.stereotype.Service
                    public class Client {
                      private void reset() {}
                      private void clear() {}
                    }
                    """))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.Conflict;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(methods = "clear", accept = Conflict.OVERRIDE) Client client = new Client();
                  void use() { client.clear(); client.reset(); }
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";

    String result = workspace.apply(accessFix(workspace, test, "reset();").get(0)).get(test);

    assertThat(result)
        .contains(
            "@GlassBoxFor(methods = {\"clear\", \"reset\"},"
                + " accept = {Conflict.OVERRIDE, Conflict.FRAMEWORK}, reason = \"\") Client client");
  }

  @Test
  void theMissingAttributesGoIntoEmptyParenthesesOrAfterTheLastAttribute() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class Calc {
                  @GlassBox() private int state;
                  @GlassBox(visibility = "public") private int count;
                }
                """)
            .parse();
    String calc = "main/com/acme/Calc.java";
    Policy strict = Policy.builder().requiredAttributes(List.of("value", "until")).build();

    GlassBoxFixes.Fix empty =
        GlassBoxFixes.forMissingAttributes(
                workspace.unit(calc), workspace.offset(calc, "@GlassBox()"), strict)
            .get(0);
    GlassBoxFixes.Fix last =
        GlassBoxFixes.forMissingAttributes(
                workspace.unit(calc), workspace.offset(calc, "@GlassBox(visibility"), strict)
            .get(0);

    assertThat(workspace.apply(empty).get(calc))
        .contains("@GlassBox(value = \"\", until = \"\") private int state;");
    assertThat(workspace.apply(last).get(calc))
        .contains(
            "@GlassBox(visibility = \"public\", value = \"\", until = \"\") private int count;");
  }

  @Test
  void offersNothingForAnElementTheProjectCannotOpenOrHasOpenedAlready() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class Calc { @GlassBox("why") private int opened; }
                class Helper { private int hidden; }
                """)
            .test(
                "com/acme/CalcTest.java",
                """
                package com.acme;
                class CalcTest {
                  int use(Calc calc, Helper helper) { return calc.opened + helper.hidden; }
                }
                """)
            .parse();
    String test = "test/com/acme/CalcTest.java";

    // Opened already, and a type of a unit named after another type: no session for it.
    assertThat(accessFix(workspace, test, "opened +")).isEmpty();
    assertThat(accessFix(workspace, test, "hidden;")).isEmpty();
  }

  @Test
  void anAccessOutsideATypeOffersOpeningForAllTestsOnly() {
    Workspace workspace =
        new Workspace(dir)
            .main("com/acme/Calc.java", CALC)
            .test(
                "com/acme/other/CalcTest.java",
                """
                package com.acme.other;
                import com.acme.Calc.Rate;
                class CalcTest {}
                """)
            .parse();
    String test = "test/com/acme/other/CalcTest.java";

    assertThat(accessFix(workspace, test, "Rate;"))
        .extracting(GlassBoxFixes.Fix::label)
        .containsExactly("Open 'Rate' for tests with @GlassBox");
  }

  @Test
  void theFixForOneTestClassIsLeftOutWhereNoSecondSessionAnnotatesTheElement() {
    Workspace workspace =
        new Workspace(dir)
            .main("com/acme/Calc.java", CALC)
            .main("com/acme/Other.java", "package com.acme;\npublic class Other {}\n")
            .test("com/acme/CalcTest.java", USES_STATE)
            .parse();
    String test = "test/com/acme/CalcTest.java";
    ITypeBinding other = workspace.find("com.acme.Other");
    GlassBoxFixes.Project noSecond = new Delegating(workspace, type -> null);
    GlassBoxFixes.Project wrongUnit =
        new Delegating(workspace, type -> workspace.sessionFor(other));

    assertThat(forState(workspace, test, noSecond)).hasSize(1);
    assertThat(forState(workspace, test, wrongUnit)).hasSize(1);
  }

  @Test
  void aLibraryMemberItsDeclarationSelectsAlreadyGetsNoFix() {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(methods = "reset", reason = "why") Client client = new Client();
                  void use() { client.reset(); }
                }
                """)
            .parse();

    assertThat(accessFix(workspace, "test/com/acme/ClientTest.java", "reset();")).isEmpty();
  }

  @Test
  void aFieldOfAnOuterClassIsNotTheDeclarationOfANestedTestClass() {
    Workspace workspace =
        new Workspace(dir)
            .library(LIBRARY)
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                class ClientTest {
                  Client client = new Client();
                  class Inner { void use() { client.reset(); } }
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";

    assertThat(workspace.apply(accessFix(workspace, test, "reset();").get(0)).get(test))
        .contains("  Client client = new Client();")
        .contains(
            "@GlassBoxFor(type = Client.class, methods = \"reset\", reason = \"\")\n  class Inner");
  }

  @Test
  void anAnnotationOfNoFrameworkAcceptsNoConflict() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                public class Calc { @Deprecated private int state; }
                """)
            .test("com/acme/CalcTest.java", USES_STATE)
            .parse();

    assertThat(
            workspace
                .apply(accessFix(workspace, TEST, "state;").get(0))
                .get("main/com/acme/Calc.java"))
        .contains("@GlassBox(\"\") @Deprecated private int state;");
  }

  @Test
  void aProjectWithoutAPolicyOfItsOwnHasTheDefaults() {
    Workspace workspace = new Workspace(dir);

    assertThat(new Delegating(workspace, workspace::sessionFor).policy())
        .isEqualTo(Policy.defaults());
  }

  @Test
  void theMissingAttributesFixNeedsAGlassBoxAnnotationAtThePlace() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                class Calc { @Deprecated private int state; }
                """)
            .parse();
    String main = "main/com/acme/Calc.java";
    Policy strict = Policy.builder().requiredAttributes(List.of("value", "until")).build();

    assertThat(
            GlassBoxFixes.forMissingAttributes(
                workspace.unit(main), workspace.offset(main, "@Deprecated"), strict))
        .isEmpty();
    assertThat(
            GlassBoxFixes.forMissingAttributes(
                workspace.unit(main), workspace.offset(main, "state"), strict))
        .isEmpty();
  }

  @Test
  void addsAnAuditInTheHeaderOfATypeAnAbstractMethodAndAnEnumConstant() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox("why")
                abstract class Calc {
                  @GlassBox("why") abstract int step();

                  int plain;
                }
                """)
            .main(
                "com/acme/Color.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                enum Color { @GlassBox("why") RED }
                """)
            .parse();
    String calc = "main/com/acme/Calc.java";
    String color = "main/com/acme/Color.java";

    assertThat(audit(workspace, calc, "Calc {")).hasSize(1);
    assertThat(audit(workspace, calc, "step()")).hasSize(1);
    assertThat(audit(workspace, color, "RED")).hasSize(1);
    // Not in the body of the type, between its members, nor outside any declaration.
    assertThat(audit(workspace, calc, "\n\n  int plain")).isEmpty();
    assertThat(audit(workspace, calc, "import")).isEmpty();
  }

  @Test
  void extendingADeclarationAcceptsTheFrameworkConflictOnce() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "org/springframework/stereotype/Service.java",
                    """
                    package org.springframework.stereotype;
                    @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
                    public @interface Service {}
                    """,
                    "com/acme/sdk/Client.java",
                    """
                    package com.acme.sdk;
                    @org.springframework.stereotype.Service
                    public class Client {
                      private void reset() {}
                      private void clear() {}
                    }
                    """))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.Conflict;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(methods = "clear", reason = "r") Client none = new Client();
                  @GlassBoxFor(methods = "clear", reason = "r", accept = Conflict.FRAMEWORK) Client known = new Client();
                  @GlassBoxFor(methods = "clear", reason = "r", accept = Missing.X) Client unresolved = new Client();
                  void use() { none.reset(); known.reset(); unresolved.reset(); }
                }
                """)
            .parse();
    String test = "test/com/acme/ClientTest.java";

    assertThat(workspace.apply(accessFix(workspace, test, "reset(); known").get(0)).get(test))
        .contains(
            "@GlassBoxFor(methods = {\"clear\", \"reset\"}, reason = \"r\","
                + " accept = Conflict.FRAMEWORK) Client none");
    assertThat(workspace.apply(accessFix(workspace, test, "reset(); unresolved").get(0)).get(test))
        .contains(
            "@GlassBoxFor(methods = {\"clear\", \"reset\"}, reason = \"r\","
                + " accept = Conflict.FRAMEWORK) Client known");
    assertThat(workspace.apply(accessFix(workspace, test, "reset(); }").get(0)).get(test))
        .contains(
            "@GlassBoxFor(methods = {\"clear\", \"reset\"}, reason = \"r\","
                + " accept = Conflict.FRAMEWORK) Client unresolved");
  }

  @Test
  void aCallWithoutAKnownClassNameOrArgumentListIsNotRewritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.apache.commons.lang3.reflect.ConstructorUtils;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              Object test(Adder adder, String name, Object[] args) throws Exception {
                ReflectionTestUtils.invokeMethod(Class.forName("com.acme.Missing"), "name");
                ReflectionTestUtils.invokeMethod(adder, name);
                ConstructorUtils.invokeConstructor(Class.forName("com.acme.Missing"), 7);
                ConstructorUtils.invokeConstructor(Calc.class, args);
                return ReflectionTestUtils.invokeMethod(adder, "inc", new Object[1]);
              }
            }
            """);

    assertThat(noRewrite(workspace, "invokeMethod(Class")).isEmpty();
    assertThat(noRewrite(workspace, "invokeMethod(adder, name")).isEmpty();
    assertThat(noRewrite(workspace, "invokeConstructor(Class")).isEmpty();
    assertThat(noRewrite(workspace, "invokeConstructor(Calc.class, args")).isEmpty();
    assertThat(noRewrite(workspace, "invokeMethod(adder, \"inc\"")).isEmpty();
  }

  @Test
  void aSinglePrimitiveArrayIsOneArgumentNotTheArgumentList() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Summer.java",
                """
                package com.acme;
                public class Summer { private int sum(int[] values) { return values.length; } }
                """)
            .test("org/springframework/test/util/ReflectionTestUtils.java", SPRING)
            .test(
                "com/acme/CalcTest.java",
                """
                package com.acme;
                import org.springframework.test.util.ReflectionTestUtils;
                class CalcTest {
                  Object test(Summer summer) {
                    return ReflectionTestUtils.invokeMethod(summer, "sum", new int[] {1, 2});
                  }
                }
                """)
            .parse();

    assertThat(rewrite(workspace, "invokeMethod").get("test/com/acme/CalcTest.java"))
        .contains("return summer.sum(new int[] {1, 2});");
  }

  @Test
  void aCallInACatchClauseOrUnderAnUnrelatedCatchIsRewrittenAndTheTryKept() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void helper() throws ReflectiveOperationException {}
              void inCatch(Calc calc) {
                try {
                  helper();
                } catch (ReflectiveOperationException e) {
                  ReflectionTestUtils.setField(calc, "state", 1);
                }
              }
              void unrelated(Calc calc) {
                try {
                  ReflectionTestUtils.setField(calc, "state", 2);
                } catch (RuntimeException e) {
                  throw e;
                }
              }
            }
            """);

    assertThat(rewrite(workspace, "setField(calc, \"state\", 1").get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 1;")
        .contains("catch (ReflectiveOperationException e)");
    assertThat(rewrite(workspace, "setField(calc, \"state\", 2").get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 2;")
        .contains("catch (RuntimeException e)");
  }

  @Test
  void aTryWithResourcesOrAnotherCaughtExceptionIsNotUnwrapped() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void resources(Calc calc) {
                try (java.io.StringReader reader = new java.io.StringReader("")) {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  field.set(calc, 2);
                } catch (NoSuchFieldException | IllegalAccessException e) {
                  throw new AssertionError(e);
                }
              }
              void other(Calc calc) {
                try {
                  Field other = Calc.class.getDeclaredField("state");
                  other.setAccessible(true);
                  other.set(calc, 3);
                } catch (IllegalStateException e) {
                  throw e;
                } catch (NoSuchFieldException | IllegalAccessException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    assertThat(noRewrite(workspace, "getDeclaredField(\"state\");\n      field")).isEmpty();
    assertThat(noRewrite(workspace, "getDeclaredField(\"state\");\n      other")).isEmpty();
  }

  @Test
  void localTypesOfTheEnclosingBlockLetTheTryBeUnwrapped() {
    String test =
        rewrite(
                reflection(
                    """
                    package com.acme;
                    import java.lang.reflect.Field;
                    class CalcTest {
                      void test(Calc calc) {
                        class Local {}
                        enum Kind { A }
                        record Pair(int a) {}
                        try {
                          int value = 2;
                          Field field = Calc.class.getDeclaredField("state");
                          field.setAccessible(true);
                          field.set(calc, value);
                        } catch (ReflectiveOperationException e) {
                          throw e;
                        }
                      }
                    }
                    """),
                "getDeclaredField")
            .get("test/com/acme/CalcTest.java");

    assertThat(test)
        .contains("int value = 2;")
        .contains("calc.state = value;")
        .doesNotContain("try");
  }

  @Test
  void onlyACatchThatGivesUpWithLiteralsAndTheExceptionIsUnwrapped() {
    assertThat(unwrapped("fail(\"a\" + 1 + 'c', true, null, e);")).isTrue();
    assertThat(unwrapped("throw new AssertionError(\"failed: \" + e);")).isTrue();
    assertThat(unwrapped("log(e); throw new AssertionError(e);")).isFalse();
    assertThat(unwrapped("")).isFalse();
    assertThat(unwrapped("throw new AssertionError(e) {};")).isFalse();
    assertThat(unwrapped("throw this.new Failure(e);")).isFalse();
    assertThat(unwrapped("throw new AssertionError(other);")).isFalse();
    assertThat(unwrapped("throw new AssertionError(\"a\" + other);")).isFalse();
    assertThat(unwrapped("throw new AssertionError(\"a\" + 1 + other);")).isFalse();
    assertThat(unwrapped("fail(other);")).isFalse();
    assertThat(unwrapped("throw new AssertionError(other + \"a\");")).isFalse();
    assertThat(unwrapped("throw new AssertionError(e.getMessage());")).isFalse();
    assertThat(unwrapped("log(e);")).isFalse();
    assertThat(unwrapped("count++;")).isFalse();
    assertThat(unwrapped("return;")).isFalse();
  }

  /** Whether the try around a field write is unwrapped with the given catch body. */
  private boolean unwrapped(String catchBody) {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              int count;
              Exception other;
              class Failure extends RuntimeException { Failure(Throwable cause) { super(cause); } }
              void fail(Object... values) {}
              void log(Exception e) {}
              void test(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  %s
                }
              }
            }
            """
                .formatted(catchBody));
    List<GlassBoxFixes.Fix> fixes = noRewrite(workspace, "getDeclaredField");
    if (fixes.isEmpty()) {
      return false;
    }
    String test = workspace.apply(fixes.get(0)).get("test/com/acme/CalcTest.java");
    assertThat(test).contains("calc.state = 2;");
    return !test.contains("catch (");
  }

  @Test
  void siblingTriesAroundTheUsesOfOneHandleAreBothUnwrapped() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void test(Calc calc) throws NoSuchFieldException {
                Field field = Calc.class.getDeclaredField("state");
                try {
                  field.set(calc, 1);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                }
                try {
                  field.set(calc, 2);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    assertThat(rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 1;")
        .contains("calc.state = 2;")
        .doesNotContain("try");
  }

  @Test
  void codeThatDoesNotResolveYetIsCarriedOverAsWritten() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void unresolvedThrow(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  if (calc == null) throw missing;
                  field.set(calc, 4);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
              Object unresolvedArgument(Adder adder) {
                return ReflectionTestUtils.invokeMethod(adder, "inc", missing);
              }
              void unresolvedHandleCall(Calc calc) throws Exception {
                Field unknown = Calc.class.getDeclaredField("state");
                unknown.nonexistent();
              }
            }
            """);

    // A throw of nothing known keeps no catch clause alive.
    assertThat(rewrite(workspace, "getDeclaredField(\"state\");\n      field").get(TEST))
        .contains("if (calc == null) throw missing;")
        .contains("calc.state = 4;")
        .doesNotContain("catch (");
    assertThat(rewrite(workspace, "invokeMethod").get(TEST)).contains("return adder.inc(missing);");
    assertThat(noRewrite(workspace, "getDeclaredField(\"state\");\n    unknown")).isEmpty();
  }

  @Test
  void aSuperCallInTheTryThrowsNothingTheCatchNeeds() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void test(Calc calc) {
                try {
                  super.hashCode();
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    assertThat(rewrite(workspace, "getDeclaredField").get("test/com/acme/CalcTest.java"))
        .contains("super.hashCode();")
        .contains("calc.state = 2;")
        .doesNotContain("catch (");
  }

  @Test
  void aTryStaysWhereAnInnerTryCatchesSomethingElseOrTheHelperThrowsASupertype() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Field;
            class CalcTest {
              void helper() throws ReflectiveOperationException {}
              void inner(Calc calc) {
                try {
                  Field field = Calc.class.getDeclaredField("state");
                  field.setAccessible(true);
                  try {
                    helper();
                  } catch (IllegalStateException | IllegalArgumentException ignored) {
                    throw ignored;
                  }
                  field.set(calc, 2);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
              void supertype(Calc calc) {
                try {
                  Field other = Calc.class.getDeclaredField("state");
                  other.setAccessible(true);
                  helper();
                  other.set(calc, 3);
                } catch (NoSuchFieldException e) {
                  throw new AssertionError(e);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    assertThat(
            rewrite(workspace, "getDeclaredField(\"state\");\n      field")
                .get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 2;")
        .contains("catch (ReflectiveOperationException e)");
    assertThat(
            rewrite(workspace, "getDeclaredField(\"state\");\n      other")
                .get("test/com/acme/CalcTest.java"))
        .contains("calc.state = 3;")
        .contains("catch (NoSuchFieldException e)");
  }

  @Test
  void handleCallsTheRewriteDoesNotKnowKeepTheReflection() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.Constructor;
            import java.lang.reflect.Field;
            import java.lang.reflect.Method;
            class CalcTest {
              Object test(Calc calc, Adder adder, Object[] args) throws Exception {
                Field access = Calc.class.getDeclaredField("state");
                access.canAccess(calc);
                Field unknown = Calc.class.getDeclaredField("state");
                unknown.get();
                Constructor<Calc> count = Calc.class.getDeclaredConstructor(int.class);
                count.getParameterCount();
                Constructor<Calc> spread = Calc.class.getDeclaredConstructor(int.class);
                spread.newInstance(args);
                Method name = Adder.class.getDeclaredMethod("inc", int.class);
                name.getName();
                Method values = Adder.class.getDeclaredMethod("inc", int.class);
                values.invoke(adder, args);
                Method none = Adder.class.getDeclaredMethod("inc", int.class);
                none.invoke();
                Object missing = Calc.class.getDeclaredConstructor(String.class).newInstance("x");
                Object byName = Class.forName("com.acme.Calc").getDeclaredConstructor(String.class).newInstance("x");
                Object byNameSpread = Class.forName("com.acme.Calc").getDeclaredConstructor(int.class).newInstance(args);
                return Calc.class.getDeclaredConstructor(int.class).newInstance(args);
              }
            }
            """);

    for (String marker :
        List.of(
            "getDeclaredField(\"state\");\n    access",
            "getDeclaredField(\"state\");\n    unknown",
            "getDeclaredConstructor(int.class);\n    count",
            "getDeclaredConstructor(int.class);\n    spread",
            "getDeclaredMethod(\"inc\", int.class);\n    name",
            "getDeclaredMethod(\"inc\", int.class);\n    values",
            "getDeclaredMethod(\"inc\", int.class);\n    none",
            "newInstance(\"x\")",
            "getDeclaredConstructor(String.class).newInstance(\"x\");\n    Object byNameSpread",
            "getDeclaredConstructor(int.class).newInstance(args);\n    return",
            "newInstance(args);\n  }")) {
      assertThat(noRewrite(workspace, marker)).as(marker).isEmpty();
    }
  }

  @Test
  void aBoxingCastThatIsDereferencedIsKeptSoTheRewriteCompiles() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              String test(Calc calc) {
                return ((Integer) ReflectionTestUtils.getField(calc, "state")).toString();
              }
            }
            """);

    String test = rewrite(workspace, "getField").get("test/com/acme/CalcTest.java");
    Workspace after =
        new Workspace(dir.resolve("after"))
            .main("com/acme/Calc.java", CALC.replace("private int state", "int state"))
            .test("com/acme/CalcTest.java", test)
            .parse();

    assertThat(after.problems("test/com/acme/CalcTest.java")).as(test).isEmpty();
  }

  @Test
  void aBoxingCastThatChoosesAnOverloadIsKept() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void test(Calc calc, java.util.List<Integer> values) {
                values.remove((Integer) ReflectionTestUtils.getField(calc, "state"));
              }
            }
            """);

    String test = rewrite(workspace, "getField").get("test/com/acme/CalcTest.java");

    // Without the cast, List.remove(int) removes by index instead of List.remove(Object).
    assertThat(test).contains("values.remove((Integer) calc.state);");
  }

  @Test
  void theImportOfACaughtReflectionExceptionGoesWithItsUnwrappedTry() {
    Workspace workspace =
        reflection(
            """
            package com.acme;
            import java.lang.reflect.InvocationTargetException;
            import java.lang.reflect.Method;
            class CalcTest {
              void test(Adder adder) {
                try {
                  Method inc = Adder.class.getDeclaredMethod("inc", int.class);
                  inc.setAccessible(true);
                  inc.invoke(adder, 1);
                } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    String test = rewrite(workspace, "getDeclaredMethod").get("test/com/acme/CalcTest.java");

    assertThat(test).contains("adder.inc(1);").doesNotContain("catch (");
    assertThat(test).doesNotContain("import java.lang.reflect.InvocationTargetException;");
  }

  private static List<GlassBoxFixes.Fix> audit(Workspace workspace, String path, String marker) {
    return GlassBoxFixes.forAudit(
        workspace.unit(path), workspace.source(path), workspace.offset(path, marker));
  }

  private static List<GlassBoxFixes.Fix> forState(
      Workspace workspace, String path, GlassBoxFixes.Project project) {
    return GlassBoxFixes.forAccessError(
        workspace.unit(path), workspace.source(path), workspace.offset(path, "state;"), 0, project);
  }

  /** The workspace with another answer for a second session, and the default policy. */
  private record Delegating(
      Workspace workspace, java.util.function.Function<ITypeBinding, Session> second)
      implements GlassBoxFixes.Project {

    @Override
    public Openers.Origin originOf(ITypeBinding type) {
      return workspace.originOf(type);
    }

    @Override
    public Session sessionFor(ITypeBinding type) {
      return workspace.sessionFor(type);
    }

    @Override
    public Session newSessionFor(ITypeBinding type) {
      return second.apply(type);
    }

    @Override
    public ITypeBinding find(String binaryName) {
      return workspace.find(binaryName);
    }
  }

  private static List<GlassBoxFixes.Fix> accessFix(
      Workspace workspace, String path, String marker) {
    int offset = workspace.offset(path, marker);
    return GlassBoxFixes.forAccessError(
        workspace.unit(path), workspace.source(path), offset, 0, workspace);
  }

  private static Map<String, String> rewrite(Workspace workspace, String marker) {
    return workspace.apply(workspace(workspace, "test/com/acme/CalcTest.java", marker));
  }

  private static List<GlassBoxFixes.Fix> noRewrite(Workspace workspace, String marker) {
    String path = "test/com/acme/CalcTest.java";
    return GlassBoxFixes.forReflection(
        workspace.unit(path), workspace.source(path), workspace.offset(path, marker), workspace);
  }

  private static GlassBoxFixes.Fix workspace(Workspace workspace, String path, String marker) {
    int offset = workspace.offset(path, marker);
    List<GlassBoxFixes.Fix> fixes =
        GlassBoxFixes.forReflection(
            workspace.unit(path), workspace.source(path), offset, workspace);
    assertThat(fixes).as("a rewrite at " + marker).hasSize(1);
    return fixes.get(0);
  }
}
