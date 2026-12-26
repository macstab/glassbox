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

  public void testAJdkClassIsNotRewrittenAsGlassBoxCannotOpenIt() {
    assertNotOffered(
        """
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          Object test(java.util.ArrayList<String> list) {
            return ReflectionTestUtils.getField(list, "size");
          }
        }
        """,
        "getField");
  }

  public void testAnInterfaceMemberIsNotRewrittenAsGlassBoxCannotOpenIt() {
    myFixture.addClass(
        "package com.acme; public interface Secret { private int secret() { return 1; } }");

    assertNotOffered(
        """
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          Object test(Secret secret) {
            return ReflectionTestUtils.invokeMethod(secret, "secret");
          }
        }
        """,
        "invokeMethod");
  }

  public void testAMemberRestrictedToOtherTestClassesIsNotRewritten() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Guarded {
          @GlassBox(value = "why", testClasses = "OtherTest") private int state;
        }
        """);

    assertNotOffered(
        """
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          Object test(Guarded guarded) {
            return ReflectionTestUtils.getField(guarded, "state");
          }
        }
        """,
        "getField");
  }

  public void testAMemberOpenedForThisTestClassIsRewrittenWithoutAnotherGlassBox() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Guarded {
          @GlassBox(value = "why", testClasses = "CalcTest") private int state;
        }
        """);

    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              Object test(Guarded guarded) {
                return ReflectionTestUtils.getField(guarded, "state");
              }
            }
            """);

    assertContains(result, "return guarded.state;");
    assertEquals(1, text("com/acme/Guarded.java").split("@GlassBox\\(", -1).length - 1);
  }

  /** Neither the intention nor the inspection offers the rewrite at the call. */
  private void assertNotOffered(String body, String caretAt) {
    myFixture.enableInspections(new ReflectionInspection());
    myFixture.addFileToProject("test/com/acme/CalcTest.java", "package com.acme;\n" + body);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo(caretAt);
    assertFalse(hasIntention(ACTION));
    assertEquals(
        List.of(),
        myFixture.doHighlighting().stream()
            .map(info -> String.valueOf(info.getDescription()))
            .filter(description -> description.startsWith("Reflective access"))
            .toList());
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

  public void testCallsOnLocalsThatHoldNoReflectionHandleAreCheckedThemselves() {
    myFixture.enableInspections(new ReflectionInspection());
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          void test(Calc calc) {
            int[] values = {1};
            values.clone();
            Unknown unknown = null;
            unknown.run();
            var anonymous = new Object() { void run() {} };
            anonymous.run();
            String text = "x";
            text.length();
            ReflectionTestUtils.setField(calc, "state", 3);
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    List<String> reported =
        myFixture
            .doHighlighting(com.intellij.lang.annotation.HighlightSeverity.WEAK_WARNING)
            .stream()
            .map(info -> String.valueOf(info.getDescription()))
            .filter(description -> description.startsWith("Reflective access"))
            .toList();

    assertEquals(
        List.of(
            "Reflective access to 'Calc.state'; GlassBox turns it into plain Java that the compiler checks"),
        reported);
  }

  public void testAChainedJdkLookupIsRewritten() {
    String result =
        rewrite(
            ".get(calc)",
            """
            class CalcTest {
              int test(Calc calc) throws Exception {
                return (int) Calc.class.getDeclaredField("state").get(calc);
              }
            }
            """);

    assertContains(result, "return calc.state;");
  }

  public void testAChainedJdkLookupThatIsNoAccessOrLeavesADeadCatchIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          String name() throws Exception {
            return Calc.class.getDeclaredField("state").getName();
          }
          void test(Calc calc) {
            try {
              System.out.println(Calc.class.getDeclaredField("state").get(calc));
            } catch (NoSuchFieldException | IllegalAccessException e) {
              System.out.println(e);
            }
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo(".getName()");
    assertFalse(hasIntention(ACTION));
    moveCaretTo(".get(calc)");
    assertFalse(hasIntention(ACTION));
  }

  public void testAHandleDeclaredWithAnotherVariableKeepsTheOther() {
    String result =
        rewrite(
            "getDeclaredField",
            """
            import java.lang.reflect.Field;
            class CalcTest {
              Field test(Calc calc) throws Exception {
                Field field = Calc.class.getDeclaredField("state"), other = null;
                field.setAccessible(true);
                field.set(calc, 4);
                return other;
              }
            }
            """);

    assertContains(result, "calc.state = 4;");
    assertContains(result, "Field other = null;");
  }

  public void testAFieldHandleUsedForAnythingButAPlainAccessIsNotRewritten() {
    for (String use :
        List.of(
            "field.canAccess(calc);",
            "field.unknown(calc);",
            "Object read = field.get(calc, calc);",
            "field.set(calc);")) {
      write(
          "test/com/acme/CalcTest.java",
          """
          package com.acme;
          import java.lang.reflect.Field;
          class CalcTest {
            void test(Calc calc) throws Exception {
              Field field = Calc.class.getDeclaredField("state");
              %s
            }
          }
          """
              .formatted(use));
      myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

      moveCaretTo("getDeclaredField");
      assertFalse(use, hasIntention(ACTION));
    }
  }

  public void testHandlesWhoseArgumentsCannotBeToldAreNotRewritten() {
    for (String use :
        List.of(
            "Constructor<Calc> c = Calc.class.getDeclaredConstructor(int.class); c.getName();",
            "Constructor<Calc> c = Calc.class.getDeclaredConstructor(int.class);"
                + " Object made = c.newInstance(values);",
            "Method m = Adder.class.getDeclaredMethod(\"inc\", int.class); m.getName();",
            "Method m = Adder.class.getDeclaredMethod(\"inc\", int.class);"
                + " Object sum = m.invoke(new Adder(), values);",
            "Class<?> type = Class.forName(\"com.acme.Calc$Rate\");"
                + " Object rate = type.getDeclaredConstructor(String.class).newInstance(\"x\");",
            "Class<?> type = Class.forName(\"com.acme.Calc$Rate\");"
                + " Object rate = type.getDeclaredConstructor().newInstance(values);")) {
      write(
          "test/com/acme/CalcTest.java",
          """
          package com.acme;
          import java.lang.reflect.Constructor;
          import java.lang.reflect.Method;
          class CalcTest {
            void test(Object[] values) throws Exception {
              %s
            }
          }
          """
              .formatted(use));
      myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

      moveCaretTo(use.contains("forName") ? "forName" : "getDeclared");
      assertFalse(use, hasIntention(ACTION));
    }
  }

  public void testAConstructorWhoseTypeOrArgumentsCannotBeToldIsNotRewritten() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.apache.commons.lang3.reflect.ConstructorUtils;
        class CalcTest {
          Object unknownType(Class<?> type) { return ConstructorUtils.invokeConstructor(type, 1); }
          Object unknownArguments(Object[] values) {
            return ConstructorUtils.invokeConstructor(Calc.class, values);
          }
          Object noElements() { return ConstructorUtils.invokeConstructor(Calc.class, new Object[1]); }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("invokeConstructor(type");
    assertFalse(hasIntention(ACTION));
    moveCaretTo("invokeConstructor(Calc.class, values");
    assertFalse(hasIntention(ACTION));
    moveCaretTo("invokeConstructor(Calc.class, new");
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

  public void testAMethodThatTakesOtherParametersIsNotFound() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import java.lang.reflect.Method;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          Object viaFramework(Adder adder) { return ReflectionTestUtils.invokeMethod(adder, "inc"); }
          Object viaJdk(Calc calc) throws Exception {
            Method method = Calc.class.getDeclaredMethod("twice", long.class);
            return method.invoke(calc, 3L);
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("invokeMethod");
    assertFalse(hasIntention(ACTION));
    moveCaretTo("getDeclaredMethod");
    assertFalse(hasIntention(ACTION));
  }

  public void testAPrimitiveArrayIsOneArgument() {
    myFixture.addClass(
        "package com.acme; public class Summer { private int sum(int[] values) { return 0; } }");

    String result =
        rewrite(
            "invokeMethod",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              int test(Summer summer, int[] values) {
                return ReflectionTestUtils.invokeMethod(summer, "sum", values);
              }
            }
            """);

    assertContains(result, "return summer.sum(values);");
  }

  public void testAUseInACatchOrInATryWithoutReflectionCatchKeepsTheTry() {
    String result =
        rewrite(
            "setField(calc, \"state\", 1)",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              void test(Calc calc) {
                try {
                  ReflectionTestUtils.setField(calc, "state", 1);
                } catch (IllegalStateException e) {
                  ReflectionTestUtils.setField(calc, "state", 2);
                }
              }
            }
            """);

    assertContains(result, "try { calc.state = 1; } catch (IllegalStateException e) {");

    String inCatch =
        rewrite(
            "setField",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CatchTest {
              void test(Calc calc) {
                try {
                  calc.hashCode();
                } catch (IllegalStateException e) {
                  ReflectionTestUtils.setField(calc, "state", 2);
                }
              }
            }
            """,
            "CatchTest");

    assertContains(inCatch, "catch (IllegalStateException e) { calc.state = 2; }");
  }

  public void testSiblingTriesThatOnlyCaughtTheReflectionAreAllUnwrapped() {
    String result =
        rewrite(
            "getDeclaredField",
            """
            import java.lang.reflect.Field;
            class CalcTest {
              void test(Calc calc) throws NoSuchFieldException {
                Field field = Calc.class.getDeclaredField("state");
                field.setAccessible(true);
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

    assertContains(result, "calc.state = 1; calc.state = 2;");
    assertFalse(result, result.contains("try"));
  }

  public void testATryThatCannotBeUnwrappedBlocksTheRewrite() {
    for (String shape :
        List.of(
            // resources stay
            "try (java.io.StringReader reader = new java.io.StringReader(\"\")) { WRITE }"
                + " catch (IllegalAccessException e) { throw new AssertionError(e); }",
            // another exception is caught too
            "try { WRITE } catch (IllegalAccessException e) { throw new AssertionError(e); }"
                + " catch (RuntimeException e) { throw e; }",
            // the catch makes something of its own
            "try { WRITE } catch (IllegalAccessException e) { throw new RuntimeException(e) {}; }",
            "try { WRITE } catch (IllegalAccessException e) { throw this.new Failure(e); }",
            "try { WRITE } catch (IllegalAccessException e) { count++; }",
            "try { WRITE } catch (IllegalAccessException e) { e.printStackTrace(); }",
            "try { WRITE } catch (IllegalAccessException e) { fail(e.getMessage()); }",
            "try { WRITE } catch (IllegalAccessException e) { throw new AssertionError(MESSAGE); }",
            "try { WRITE } catch (IllegalAccessException e) { throw new AssertionError(CalcTest.MESSAGE); }",
            "try { WRITE } catch (IllegalAccessException e) { throw new AssertionError(\"no \" + e.getMessage()); }")) {
      write(
          "test/com/acme/CalcTest.java",
          """
          package com.acme;
          import org.apache.commons.lang3.reflect.FieldUtils;
          class CalcTest {
            static final String MESSAGE = "no";
            int count;
            class Failure extends RuntimeException { Failure(Throwable cause) { super(cause); } }
            static void fail(Object message) {}
            void test(Calc calc) {
              %s
            }
          }
          """
              .formatted(
                  shape.replace(
                      "WRITE", "FieldUtils.writeDeclaredField(calc, \"state\", 5, true);")));
      myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

      moveCaretTo("writeDeclaredField");
      assertFalse(shape, hasIntention(ACTION));
    }
  }

  public void testACatchThatOnlyGivesUpIsUnwrapped() {
    List<String> handlers =
        List.of(
            "throw e;",
            "fail(\"reflection failed: \" + e);",
            "throw new AssertionError(\"reflection failed: \" + e);");
    for (int i = 0; i < handlers.size(); i++) {
      String handler = handlers.get(i);
      String result =
          rewrite(
              "writeDeclaredField",
              """
              import org.apache.commons.lang3.reflect.FieldUtils;
              class Catch%dTest {
                static void fail(Object message) {}
                void test(Calc calc) throws IllegalAccessException {
                  try {
                    FieldUtils.writeDeclaredField(calc, "state", 5, true);
                  } catch (IllegalAccessException e) {
                    %s
                  }
                }
              }
              """
                  .formatted(i, handler),
              "Catch" + i + "Test");

      assertContains(result, "calc.state = 5;");
      assertFalse(handler + "\n" + result, result.contains("catch"));
    }
  }

  public void testATryInALambdaIsUnwrappedThere() {
    String result =
        rewrite(
            "writeDeclaredField",
            """
            import org.apache.commons.lang3.reflect.FieldUtils;
            class CalcTest {
              void helper() {}
              Runnable test(Calc calc) {
                return () -> {
                  try {
                    helper();
                    FieldUtils.writeDeclaredField(calc, "state", 5, true);
                  } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                  }
                };
              }
            }
            """);

    assertContains(result, "helper(); calc.state = 5;");
    assertFalse(result, result.contains("catch"));
  }

  public void testATryStaysWhenWhatTheBodyStillThrowsIsNotCaughtInside() {
    String result =
        rewrite(
            "writeDeclaredField",
            """
            import org.apache.commons.lang3.reflect.FieldUtils;
            class CalcTest {
              static class Base { Base(Object value) {} }
              Object helper() throws IllegalAccessException { return null; }
              void test(Calc calc) {
                try {
                  Object holder = new Base(helper()) {};
                  try {
                    helper();
                  } finally {
                    holder.hashCode();
                  }
                  try {
                    helper();
                  } catch (IllegalStateException other) {
                    throw other;
                  }
                  FieldUtils.writeDeclaredField(calc, "state", 5, true);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    assertContains(result, "calc.state = 5;");
    assertContains(result, "catch (IllegalAccessException e)");
  }

  public void testATryStaysWhenTheBodyThrowsASupertypeOfTheCaughtException() {
    String result =
        rewrite(
            "writeDeclaredField",
            """
            import org.apache.commons.lang3.reflect.FieldUtils;
            class CalcTest {
              void helper() throws ReflectiveOperationException {}
              void test(Calc calc) throws ReflectiveOperationException {
                try {
                  helper();
                  FieldUtils.writeDeclaredField(calc, "state", 5, true);
                } catch (IllegalAccessException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """);

    assertContains(result, "calc.state = 5;");
    assertContains(result, "catch (IllegalAccessException e)");
  }

  public void testBrokenCatchesAndThrowsAreNotUnwrapped() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.apache.commons.lang3.reflect.FieldUtils;
        class CalcTest {
          void test(Calc calc) {
            try {
              throw;
              throw missing;
              FieldUtils.writeDeclaredField(calc, "state", 5, true);
            } catch () {
            } catch (IllegalAccessException e) {
              throw new AssertionError(e);
            }
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("writeDeclaredField");
    assertFalse(hasIntention(ACTION));

    write(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.apache.commons.lang3.reflect.FieldUtils;
        class CalcTest {
          void test(Calc calc) {
            try {
              FieldUtils.writeDeclaredField(calc, "state", 5, true);
            } catch (IllegalAccessException e)
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");

    moveCaretTo("writeDeclaredField");
    assertFalse(hasIntention(ACTION));
  }

  public void testAPackagePrivateClassTheTestCanNameGetsNoGlassBox() {
    myFixture.addClass("package com.acme; class Vault { private int code; }");
    rewrite(
        "ReflectionTestUtils.",
        """
        import org.springframework.test.util.ReflectionTestUtils;
        class VaultTest {
          Object test(Vault vault) {
            return ReflectionTestUtils.getField(vault, "code");
          }
        }
        """,
        "VaultTest");
    String vault = text("com/acme/Vault.java");
    assertFalse(vault, vault.substring(0, vault.indexOf("class Vault")).contains("@GlassBox"));
    assertContains(vault, "@GlassBox(\"\") private int code;");
  }

  public void testABoxingCastTheNewAccessMakesRedundantIsDropped() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              Integer test(Calc calc) {
                return (Integer) ReflectionTestUtils.getField(calc, "state");
              }
            }
            """);
    assertContains(result, "return calc.state;");
  }

  public void testABoxingCastBeforeAMemberCallIsKept() {
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class CalcTest {
              String test(Calc calc) {
                return ((Integer) ReflectionTestUtils.getField(calc, "state")).toString();
              }
            }
            """);
    assertContains(result, "return ((Integer) calc.state).toString();");
  }

  /** A class whose opened members declare checked exceptions, for the exception checks. */
  private void addLoader() {
    myFixture.addClass(
        """
        package com.acme;
        public class Loader {
          private Loader(String path) throws java.io.IOException {}
          public Loader() {}
          private Object load() throws java.io.IOException { return null; }
          private Object find() throws ClassNotFoundException { return null; }
          private Object check() throws IllegalStateException { return null; }
        }
        """);
  }

  /** Opens {@code body} as a test class and tells whether the rewrite is offered at the caret. */
  private boolean offered(String caretAt, String body) {
    write("test/com/acme/LoaderTest.java", "package com.acme;\n" + body);
    myFixture.configureFromTempProjectFile("test/com/acme/LoaderTest.java");
    moveCaretTo(caretAt);
    return hasIntention(ACTION);
  }

  public void testACallWhoseCheckedExceptionWouldBeUnhandledIsNotOffered() {
    addLoader();
    assertFalse(
        offered(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class LoaderTest {
              Object test(Loader loader) {
                return ReflectionTestUtils.invokeMethod(loader, "load");
              }
            }
            """));
  }

  public void testACallWhoseCheckedExceptionTheTestDeclaresIsRewritten() {
    addLoader();
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class LoaderTest {
              Object test(Loader loader) throws java.io.IOException {
                return ReflectionTestUtils.invokeMethod(loader, "load");
              }
            }
            """,
            "LoaderTest");
    assertContains(result, "return loader.load();");
  }

  public void testACallWhoseCheckedExceptionATryThatStaysCatchesIsRewritten() {
    addLoader();
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class LoaderTest {
              Object test(Loader loader) {
                try {
                  return ReflectionTestUtils.invokeMethod(loader, "load");
                } catch (java.io.IOException e) {
                  return null;
                }
              }
            }
            """,
            "LoaderTest");
    assertContains(result, "return loader.load();");
    assertContains(result, "catch (java.io.IOException e)");
  }

  public void testACallWhoseCheckedExceptionTheLambdaDeclaresIsRewritten() {
    addLoader();
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class LoaderTest {
              java.util.concurrent.Callable<Object> test(Loader loader) {
                return () -> ReflectionTestUtils.invokeMethod(loader, "load");
              }
            }
            """,
            "LoaderTest");
    assertContains(result, "return () -> loader.load();");
  }

  public void testACallWithADeclaredUncheckedExceptionIsRewritten() {
    addLoader();
    String result =
        rewrite(
            "ReflectionTestUtils.",
            """
            import org.springframework.test.util.ReflectionTestUtils;
            class LoaderTest {
              Object test(Loader loader) {
                return ReflectionTestUtils.invokeMethod(loader, "check");
              }
            }
            """,
            "LoaderTest");
    assertContains(result, "return loader.check();");
  }

  public void testACreationWhoseCheckedExceptionWouldBeUnhandledIsNotOffered() {
    addLoader();
    assertFalse(
        offered(
            "ConstructorUtils.",
            """
            import org.apache.commons.lang3.reflect.ConstructorUtils;
            class LoaderTest {
              Object test() {
                return ConstructorUtils.invokeConstructor(Loader.class, "p");
              }
            }
            """));
  }

  public void testAChainedJdkCallWhoseCheckedExceptionWouldBeUnhandledIsNotOffered() {
    addLoader();
    assertFalse(
        offered(
            ".invoke(",
            """
            class LoaderTest {
              Object test(Loader loader) throws ReflectiveOperationException {
                return Loader.class.getDeclaredMethod("load").invoke(loader);
              }
            }
            """));
  }

  public void testAJdkCallWhoseExceptionOnlyTheUnwrappedTryCaughtIsNotOffered() {
    addLoader();
    assertFalse(
        offered(
            "m.invoke",
            """
            class LoaderTest {
              Object test(Loader loader) {
                try {
                  java.lang.reflect.Method m = Loader.class.getDeclaredMethod("find");
                  m.setAccessible(true);
                  return m.invoke(loader);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """));
  }

  public void testAJdkCallWhoseExceptionTheTestDeclaresAroundTheUnwrappedTryIsRewritten() {
    addLoader();
    String result =
        rewrite(
            "m.invoke",
            """
            class LoaderTest {
              Object test(Loader loader) throws ClassNotFoundException {
                try {
                  java.lang.reflect.Method m = Loader.class.getDeclaredMethod("find");
                  m.setAccessible(true);
                  return m.invoke(loader);
                } catch (ReflectiveOperationException e) {
                  throw new AssertionError(e);
                }
              }
            }
            """,
            "LoaderTest");
    assertContains(result, "return loader.find();");
  }

  private String rewrite(String caretAt, String body) {
    return rewrite(caretAt, body, "CalcTest");
  }

  private String rewrite(String caretAt, String body, String className) {
    String path = "test/com/acme/" + className + ".java";
    write(path, "package com.acme;\n" + body);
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

  /** A class whose members are opened for one kind of access each. */
  private void addVault() {
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Vault {
          @GlassBox(value = "why", allow = "READ") private int readOnly;
          @GlassBox(value = "why", allow = "WRITE") private int writeOnly;
          @GlassBox(value = "why", allow = "READ") private int twice() { return 2; }
          @GlassBox(value = "why", allow = "CALL") private int once() { return 1; }
          @GlassBox(value = "why", allow = "READ") private Vault(String name) {}
          public Vault() {}
        }
        """);
  }

  public void testASetFieldIsOfferedOnlyWhereTheFieldMayBeWritten() {
    addVault();
    String test =
        """
        import org.springframework.test.util.ReflectionTestUtils;
        class LoaderTest {
          void write(Vault vault) { ReflectionTestUtils.setField(vault, "%s", 1); }
          Object read(Vault vault) { return ReflectionTestUtils.getField(vault, "%s"); }
        }
        """;

    assertFalse(offered("ReflectionTestUtils.setField", test.formatted("readOnly", "readOnly")));
    assertTrue(offered("ReflectionTestUtils.setField", test.formatted("writeOnly", "writeOnly")));
    assertTrue(offered("ReflectionTestUtils.getField", test.formatted("readOnly", "readOnly")));
    assertFalse(offered("ReflectionTestUtils.getField", test.formatted("writeOnly", "writeOnly")));
  }

  public void testAFieldWriteThroughAHandleIsOfferedOnlyWhereTheFieldMayBeWritten() {
    addVault();
    String test =
        """
        class LoaderTest {
          void test(Vault vault) throws ReflectiveOperationException {
            java.lang.reflect.Field f = Vault.class.getDeclaredField("%s");
            f.setAccessible(true);
            f.set(vault, 1);
          }
        }
        """;
    String both =
        """
        class LoaderTest {
          int test(Vault vault) throws ReflectiveOperationException {
            java.lang.reflect.Field f = Vault.class.getDeclaredField("%s");
            f.setAccessible(true);
            f.set(vault, 1);
            return f.getInt(vault);
          }
        }
        """;

    assertFalse(offered("f.set(", test.formatted("readOnly")));
    assertTrue(offered("f.set(", test.formatted("writeOnly")));
    assertFalse(offered("f.set(", both.formatted("readOnly")));
    assertFalse(offered("f.set(", both.formatted("writeOnly")));
  }

  public void testAMethodAndAConstructorAreOfferedOnlyWhereTheyMayBeCalled() {
    addVault();
    String invoke =
        """
        import org.springframework.test.util.ReflectionTestUtils;
        class LoaderTest {
          Object test(Vault vault) { return ReflectionTestUtils.invokeMethod(vault, "%s"); }
        }
        """;
    String create =
        """
        import org.apache.commons.lang3.reflect.ConstructorUtils;
        class LoaderTest {
          Object test() throws Exception { return ConstructorUtils.invokeConstructor(Vault.class, "p"); }
        }
        """;

    assertFalse(offered("ReflectionTestUtils.", invoke.formatted("twice")));
    assertTrue(offered("ReflectionTestUtils.", invoke.formatted("once")));
    assertFalse(offered("ConstructorUtils.", create));
  }
}
