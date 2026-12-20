/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

/**
 * Every reflection shape the rewrite understands: the utilities of Spring, commons-lang3, Mockito
 * and PowerMock, and the JDK pattern for fields, methods, constructors, classes and enums.
 */
public class ReflectionRewriteTest extends GlassBoxTestCase {

  private static final String ACTION = "Replace reflection with direct access";

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
          public static Object getField(Object target, String name) { return null; }
          public static <T> T invokeMethod(Object target, String name, Object... args) { return null; }
        }
        """);
    myFixture.addClass(
        """
        package org.apache.commons.lang3.reflect;
        public class FieldUtils {
          public static Object readField(Object target, String name, boolean force) { return null; }
          public static void writeField(Object target, String name, Object value, boolean force) {}
          public static Object readStaticField(Class<?> type, String name, boolean force) { return null; }
          public static void writeDeclaredField(Object target, String name, Object value, boolean force) throws IllegalAccessException {}
        }
        """);
    myFixture.addClass(
        """
        package org.apache.commons.lang3.reflect;
        public class MethodUtils {
          public static Object invokeMethod(Object target, boolean force, String name, Object... args) { return null; }
          public static Object invokeExactMethod(Object target, boolean force, String name, Object... args) throws ReflectiveOperationException { return null; }
          public static Object invokeMethod(Object target, String name, Object[] args, Class<?>[] types) { return null; }
        }
        """);
    myFixture.addClass(
        """
        package org.apache.commons.lang3.reflect;
        public class ConstructorUtils {
          public static <T> T invokeConstructor(Class<T> type, Object... args) { return null; }
        }
        """);
    myFixture.addClass(
        """
        package org.powermock.reflect;
        public class Whitebox {
          public static void setInternalState(Object target, String name, Object value) {}
          public static <T> T getInternalState(Object target, String name) { return null; }
        }
        """);
    myFixture.addClass(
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
        """);
    myFixture.addClass(
        """
        package com.acme;
        public class Adder {
          private int add(int a, int b) { return a + b; }
          private int inc(int a) { return a + 1; }
          private void reset() {}
        }
        """);
  }

  public void testSpringSetFieldAndGetField() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void test(Calc calc) {
                ReflectionTestUtils.setField(calc, "state", 3);
              }
            }
            """);

    assertContains(result, "calc.state = 3;");
    assertFalse("unused import removed", result.contains("import org.springframework"));
    assertGlassBox("private int state;");
    assertEquals(List.of(), accessErrors());
  }

  public void testSpringGetFieldDropsTheCast() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              int test(Calc calc) {
                return (int) ReflectionTestUtils.getField(calc, "state");
              }
            }
            """);

    assertContains(result, "return calc.state;");
  }

  public void testSpringInvokeMethodOnAStaticMethod() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              String test() {
                return ReflectionTestUtils.invokeMethod(Calc.class, "name");
              }
            }
            """);

    assertContains(result, "return Calc.name();");
    assertGlassBox("private static String name()");
  }

  public void testCommonsFieldUtilsAndStaticFields() {
    String result =
        rewrite(
            "FieldUtils.write",
            """
            import org.apache.commons.lang3.reflect.FieldUtils;
            class CalcTest {
              void test(Calc calc) throws Exception {
                FieldUtils.writeField(calc, "state", 5, true);
                Object created = FieldUtils.readStaticField(Calc.class, "created", true);
              }
            }
            """);

    assertContains(result, "calc.state = 5;");
    assertFalse(result.contains("FieldUtils.writeField"));
  }

  public void testCommonsMethodUtilsPicksTheMethodByArgumentCount() {
    myFixture.addClass(
        """
        package com.acme;
        public class Engine { private int start(int speed, String mode) { return speed; } }
        """);
    String result =
        rewrite(
            "MethodUtils.invoke",
            """
            import org.apache.commons.lang3.reflect.MethodUtils;
            class EngineTest {
              Object test(Engine engine) throws Exception {
                return MethodUtils.invokeMethod(engine, true, "start", 3, "fast");
              }
            }
            """,
            "EngineTest");

    assertContains(result, "return engine.start(3, \"fast\");");
  }

  public void testCommonsConstructorUtils() {
    String result =
        rewrite(
            "ConstructorUtils.invoke",
            """
            import org.apache.commons.lang3.reflect.ConstructorUtils;
            class CalcTest {
              Calc test() throws Exception {
                return ConstructorUtils.invokeConstructor(Calc.class, 7);
              }
            }
            """);

    assertContains(result, "return new Calc(7);");
  }

  public void testWhitebox() {
    String result =
        rewrite(
            "Whitebox.set",
            """
            import org.powermock.reflect.Whitebox;
            class CalcTest {
              void test(Calc calc) {
                Whitebox.setInternalState(calc, "state", 9);
              }
            }
            """);

    assertContains(result, "calc.state = 9;");
  }

  public void testJdkFieldPatternWithAllItsStatements() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 4;");
    assertContains(result, "return calc.state;");
    assertFalse(result, result.contains("Field field"));
    assertFalse(result, result.contains("setAccessible"));
    assertEquals(List.of(), accessErrors());
  }

  public void testJdkMethodPatternChoosesTheOverloadByParameterTypes() {
    String result =
        rewrite(
            "getDeclaredMethod",
            """
            import java.lang.reflect.Method;
            class CalcTest {
              Object test(Calc calc) throws Exception {
                Method method = Calc.class.getDeclaredMethod("twice", int.class);
                method.setAccessible(true);
                return method.invoke(calc, 21);
              }
            }
            """);

    assertContains(result, "return calc.twice(21);");
    assertGlassBox("private int twice(int value)");
  }

  public void testJdkConstructorPattern() {
    String result =
        rewrite(
            "getDeclaredConstructor",
            """
            import java.lang.reflect.Constructor;
            class CalcTest {
              Calc test() throws Exception {
                Constructor<Calc> constructor = Calc.class.getDeclaredConstructor(int.class);
                constructor.setAccessible(true);
                return constructor.newInstance(1);
              }
            }
            """);

    assertContains(result, "return new Calc(1);");
    assertGlassBox("private Calc(int state)");
  }

  public void testPrivateNestedClassThroughClassForName() {
    String result =
        rewrite(
            "forName(",
            """
            class CalcTest {
              Object test() throws Exception {
                Class<?> type = Class.forName("com.acme.Calc$Rate");
                return type.getDeclaredConstructor().newInstance();
              }
            }
            """);

    assertContains(result, "return new Calc.Rate();");
    assertGlassBox("private static class Rate");
  }

  public void testPrivateEnumConstants() {
    String result =
        rewrite(
            "forName(",
            """
            class CalcTest {
              Object[] test() throws Exception {
                Class<?> type = Class.forName("com.acme.Calc$Mode");
                return type.getEnumConstants();
              }
            }
            """);

    assertContains(result, "return Calc.Mode.values();");
    assertGlassBox("private enum Mode");
  }

  public void testAFrameworkVarargsArrayLiteralPassesItsElements() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              Object test(Adder adder) {
                return ReflectionTestUtils.invokeMethod(adder, "add", new Object[] {1, 2});
              }
            }
            """);

    assertContains(result, "return adder.add(1, 2);");
  }

  public void testAFrameworkVarargsArrayLiteralOfOneElementPassesTheElement() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              Object test(Adder adder) {
                return ReflectionTestUtils.invokeMethod(adder, "inc", new Object[] {3});
              }
            }
            """);

    assertContains(result, "return adder.inc(3);");
  }

  public void testAConstructorUtilsArrayLiteralPassesItsElements() {
    String result =
        rewrite(
            "ConstructorUtils.invoke",
            """
            import org.apache.commons.lang3.reflect.ConstructorUtils;
            class CalcTest {
              Calc test() throws Exception {
                return ConstructorUtils.invokeConstructor(Calc.class, new Object[] {7});
              }
            }
            """);

    assertContains(result, "return new Calc(7);");
  }

  public void testAFrameworkArrayThatIsNotALiteralIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          Object test(Adder adder, Object[] args) {
            return ReflectionTestUtils.invokeMethod(adder, "inc", args);
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("invokeMethod");
    assertFalse(hasIntention(ACTION));
  }

  public void testACommonsOverloadWithParameterTypesIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("invokeMethod");
    assertFalse(hasIntention(ACTION));
  }

  public void testAJdkInvokeWithAnArrayLiteralPassesItsElements() {
    String result =
        rewrite(
            "getDeclaredMethod",
            """
            import java.lang.reflect.Method;
            class CalcTest {
              Object test(Adder adder) throws Exception {
                Method method = Adder.class.getDeclaredMethod("inc", int.class);
                method.setAccessible(true);
                return method.invoke(adder, new Object[] {3});
              }
            }
            """);

    assertContains(result, "return adder.inc(3);");
  }

  public void testATryStaysWhenAHelperInItStillThrowsTheCaughtException() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 2;");
    assertContains(result, "helper();");
    assertContains(result, "catch (ReflectiveOperationException e)");
    assertEquals(List.of(), errors());
  }

  public void testATryStaysWhenAnArgumentOfTheRewrittenCallStillThrowsTheCaughtException() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = helper();");
    assertContains(result, "catch (ReflectiveOperationException e)");
    assertEquals(List.of(), errors());
  }

  public void testATryIsUnwrappedWhenTheHelperIsCaughtInsideIt() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 2;");
    assertFalse(result, result.contains("catch (ReflectiveOperationException e)"));
    assertEquals(List.of(), errors());
  }

  public void testATryIsUnwrappedWhenOnlyTheALambdaBodyStillThrowsTheCaughtException() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 2;");
    assertFalse(result, result.contains("catch (ReflectiveOperationException e)"));
    assertEquals(List.of(), errors());
  }

  public void testATryIsUnwrappedWhenOnlyTheAnAnonymousClassBodyStillThrowsTheCaughtException() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 2;");
    assertFalse(result, result.contains("catch (ReflectiveOperationException e)"));
    assertEquals(List.of(), errors());
  }

  public void testATryIsUnwrappedWhenOnlyTheALocalClassBodyStillThrowsTheCaughtException() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 2;");
    assertFalse(result, result.contains("catch (ReflectiveOperationException e)"));
    assertEquals(List.of(), errors());
  }

  public void testAVoidMethodCalledAsAStatementIsRewritten() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void test(Adder adder) {
                ReflectionTestUtils.invokeMethod(adder, "reset");
              }
            }
            """);

    assertContains(result, "adder.reset();");
  }

  public void testTheResultOfAVoidMethodIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("ReflectionTestUtils.invokeMethod");
    assertFalse(hasIntention(ACTION));
    moveCaretTo("getDeclaredMethod");
    assertFalse(hasIntention(ACTION));
  }

  public void testATryWhoseMultiCatchIsOnlyPartlyThrownIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testATryStaysWhenAGenericThrowsIsGivenTheCaughtType() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 2;");
    assertContains(result, "catch (ReflectiveOperationException e)");
    assertEquals(List.of(), errors());
  }

  public void testATryIsUnwrappedWhenAGenericThrowsIsInferredUnchecked() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 2;");
    assertFalse(result, result.contains("catch (ReflectiveOperationException e)"));
    assertEquals(List.of(), errors());
  }

  public void testATryThatOnlyCaughtReflectionExceptionsIsUnwrapped() {
    String result =
        rewrite(
            "getDeclaredField",
            """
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

    assertContains(result, "calc.state = 2;");
    assertFalse(result, result.contains("try"));
  }

  public void testAFieldHandleThatIsReadAsAnAnnotationIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
    moveCaretTo("getAnnotation");
    assertFalse(hasIntention(ACTION));
  }

  public void testAFinalFieldIsNotWrittenThroughAPlainAssignment() {
    myFixture.addClass(
        """
        package com.acme;
        public class Box { private final int fixed = 1; }
        """);
    myFixture.addFileToProject(
        "test/com/acme/BoxTest.java",
        """
        package com.acme;
        import java.lang.reflect.Field;
        class BoxTest {
          void test(Box box) throws Exception {
            Field field = Box.class.getDeclaredField("fixed");
            field.setAccessible(true);
            field.set(box, 5);
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/BoxTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
    moveCaretTo("field.set(");
    assertFalse(hasIntention(ACTION));
  }

  public void testAOneCallWriteInATryWhoseCatchWouldBecomeDeadIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.apache.commons.lang3.reflect.FieldUtils;
        class CalcTest {
          void test(Calc calc) {
            try {
              FieldUtils.writeDeclaredField(calc, "state", 5, true);
            } catch (IllegalAccessException e) {
              System.out.println(e);
            }
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("writeDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testAOneCallInvokeInATryWhoseCatchWouldBecomeDeadIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.apache.commons.lang3.reflect.MethodUtils;
        class CalcTest {
          Object test(Adder adder) {
            try {
              return MethodUtils.invokeExactMethod(adder, true, "inc", 3);
            } catch (ReflectiveOperationException e) {
              throw new AssertionError(e.getMessage());
            }
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("invokeExactMethod");
    assertFalse(hasIntention(ACTION));
  }

  public void testATryWhoseCatchInspectsTheExceptionIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredMethod");
    assertFalse(hasIntention(ACTION));
  }

  public void testATryIsKeptWhenAHoistedLocalClashesWithALaterOne() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testTwoSiblingTriesThatDeclareTheSameLocalAreNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testALocalOfANestedBlockAfterTheTryBlocksTheUnwrap() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testACatchThatLogsInAnOuterTryBlocksTheRewrite() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testNestedTriesThatCouldBothBeUnwrappedAreNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testATryWithAFinallyIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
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
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("getDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testATryWithoutBracesIsUnwrappedIntoABlock() {
    String result =
        rewrite(
            "getDeclaredField",
            """
            import java.lang.reflect.Field;
            class CalcTest {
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

    assertContains(result, "calc.state = 2;");
    assertFalse(result, result.contains("try"));
  }

  public void testLibraryClassesAreOpenedWithGlassBoxFor() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import com.acme.sdk.Client;
            import org.springframework.test.util.ReflectionTestUtils;
            class ClientTest {
              Client client = new Client();
              void test() {
                ReflectionTestUtils.setField(client, "retries", 3);
              }
            }
            """,
            "ClientTest");

    assertContains(result, "client.retries = 3;");
    assertContains(result, "@GlassBoxFor(fields = \"retries\", reason = \"\")");
    assertEquals(List.of(), accessErrors());
  }

  public void testTheInspectionReportsAndFixesReflection() {
    myFixture.enableInspections(new ReflectionInspection());
    myFixture.addFileToProject(
        "test/com/acme/InspectedTest.java",
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class InspectedTest {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 1);
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/InspectedTest.java");

    var warnings =
        myFixture.doHighlighting().stream()
            .filter(info ->
                info.getDescription() != null
                    && info.getDescription().startsWith("Reflective access"))
            .toList();

    assertEquals(1, warnings.size());
    assertTrue(warnings.get(0).getDescription().contains("'Calc.state'"));
  }

  public void testTheInspectionReportsALookupOnAClassVariable() {
    myFixture.enableInspections(new ReflectionInspection());
    myFixture.addFileToProject(
        "test/com/acme/ClassVariableTest.java",
        """
        package com.acme;
        import java.lang.reflect.Field;
        class ClassVariableTest {
          void test(Calc calc) throws Exception {
            Class<Calc> type = Calc.class;
            var inferred = Calc.class;
            Field first = type.getDeclaredField("state");
            Field second = inferred.getDeclaredField("state");
            first.setInt(calc, 1);
            second.setInt(calc, 2);
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/ClassVariableTest.java");

    var warnings =
        myFixture.doHighlighting().stream()
            .filter(info ->
                info.getDescription() != null
                    && info.getDescription().startsWith("Reflective access"))
            .toList();

    // The two lookups, not the use of the Field variable that belongs to the first.
    assertEquals(2, warnings.size());
  }

  public void testMainCodeIsNotRewritten() {
    myFixture.addFileToProject(
        "com/acme/Main.java",
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class Main {
          void run(Calc calc) { ReflectionTestUtils.setField(calc, "state", 1); }
        }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Main.java");
    moveCaretTo("setField");

    assertFalse(hasIntention(ACTION));
  }

  public void testAConstructorIsNoMethodToInvoke() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import java.lang.reflect.Method;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          Object viaFramework(Calc calc) { return ReflectionTestUtils.invokeMethod(calc, "Calc", 3); }
          Object viaJdk(Calc calc) throws Exception {
            Method method = Calc.class.getDeclaredMethod("Calc", int.class);
            return method.invoke(calc, 3);
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("invokeMethod");
    assertFalse(hasIntention(ACTION));
    moveCaretTo("getDeclaredMethod");
    assertFalse(hasIntention(ACTION));
  }

  private String rewrite(String caretAt, String body) {
    return rewrite(caretAt, body, "CalcTest");
  }

  private String rewrite(String caretAt, String body, String className) {
    String path = "test/com/acme/" + className + ".java";
    myFixture.addFileToProject(path, "package com.acme;\n" + body);
    myFixture.configureFromTempProjectFile(path);
    moveCaretTo(caretAt);
    myFixture.launchAction(intention(ACTION));
    String result = myFixture.getFile().getText();
    assertEquals(result, List.of(), errors());
    return result;
  }

  /** The compile errors of the file; the access errors GlassBox opens are not. */
  private List<String> errors() {
    return myFixture.doHighlighting(com.intellij.lang.annotation.HighlightSeverity.ERROR).stream()
        .map(info -> String.valueOf(info.getDescription()))
        .filter(description ->
            !description.contains("has private access") && !description.startsWith("Cannot access"))
        .toList();
  }

  private void assertGlassBox(String declaration) {
    String calc = text("com/acme/Calc.java");
    int index = calc.indexOf(declaration);
    assertTrue(calc, index > 0);
    String before =
        calc.substring(
            Math.max(0, calc.lastIndexOf('\n', calc.lastIndexOf('\n', index) - 1)), index);
    assertTrue("@GlassBox before " + declaration + " in\n" + calc, before.contains("@GlassBox"));
  }

  private static void assertContains(String text, String expected) {
    assertTrue(
        "expected <" + expected + "> in\n" + text, text.replaceAll("\\s+", " ").contains(expected));
  }
}
