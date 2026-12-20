/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.lang.reflect.Field;
import java.net.URL;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

import org.netbeans.api.java.source.CompilationInfo;
import org.netbeans.api.java.source.JavaSource;
import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.util.TreePath;

/**
 * Proves {@link ReflectionHint} fires through the real NetBeans hints engine with the right fix
 * label; the exact rewritten text for every recognized shape is covered directly against {@code
 * StandaloneProject}/{@code glassbox-jdt-fixes} in {@code StandaloneProjectTest}, for the same
 * reason {@code OpenForTestsTest} does not call {@code applyFix} either.
 */
public class ReflectionHintTest extends NbTestCase {

  private static final String ANNOTATIONS =
      """
      package com.macstab.glassbox;
      public @interface GlassBox { String value() default ""; }
      """;

  private static final String CALC =
      """
      package com.acme;
      public class Calc {
        private int state;
        private Calc(int state) { this.state = state; }
        public Calc() {}
      }
      """;

  private static final String CLIENT =
      """
      package com.acme.sdk;
      public class Client {
        private int retries;
        private Client(String url) { this.url = url; }
        public Client() {}
        private String url;
      }
      """;

  private static final String SPRING =
      """
      package org.springframework.test.util;
      public abstract class ReflectionTestUtils {
        public static void setField(Object target, String name, Object value) {}
      }
      """;

  public ReflectionHintTest(String name) {
    super(name);
  }

  public void testRewritesSpringReflectionTestUtils() throws Exception {
    String test =
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 3);
          }
        }
        """;

    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", test)
        .input("src/test/java/org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS)
        .run(ReflectionHint.class)
        .findWarning(
            Positions.span(test, "ReflectionTestUtils.setField(calc, \"state\", 3)")
                + ":verifier:Replace reflection with direct access to 'Calc.state' (GlassBox)")
        .assertFixes("Replace reflection with direct access to 'Calc.state' (GlassBox)");
  }

  public void testOffersNothingForOrdinaryCalls() throws Exception {
    HintTest.create()
        .input(
            "src/test/java/com/acme/CalcTest.java",
            "package com.acme; class CalcTest { int test() { return \"x\".hashCode(); } }")
        .run(ReflectionHint.class)
        .assertWarnings();
  }

  public void testOpensLibraryTargetsOfReflectionWithGlassBoxFor() throws Exception {
    HintTest.create(); // bootstraps the filesystem FileUtil.toFileObject needs
    URL library =
        LibraryJar.compile(getWorkDir().toPath(), Map.of("com/acme/sdk/Client.java", CLIENT));
    String test =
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
        """;

    HintTest.create()
        .classpath(library)
        .input("src/test/java/com/acme/ClientTest.java", test)
        .input("src/test/java/org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS)
        .run(ReflectionHint.class)
        .findWarning(
            Positions.span(test, "ReflectionTestUtils.setField(client, \"retries\", 3)")
                + ":verifier:Replace reflection with direct access to 'Client.retries' (GlassBox)")
        .assertFixes("Replace reflection with direct access to 'Client.retries' (GlassBox)");
  }

  public void testOffersNothingInAProjectWithoutGlassBox() throws Exception {
    String test =
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 3);
          }
        }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", test)
        .input("src/test/java/org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .input("src/main/java/com/acme/Calc.java", CALC);

    assertNull(compute(testFile("src/test/java/com/acme/CalcTest.java"), "setField(calc"));
  }

  public void testRewritesCommonsConstructorUtils() throws Exception {
    String test =
        """
        package com.acme;
        import org.apache.commons.lang3.reflect.ConstructorUtils;
        class CalcTest {
          Calc test() throws Exception {
            return ConstructorUtils.invokeConstructor(Calc.class, 7);
          }
        }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", test)
        .input(
            "src/test/java/org/apache/commons/lang3/reflect/ConstructorUtils.java",
            """
            package org.apache.commons.lang3.reflect;
            public class ConstructorUtils {
              public static <T> T invokeConstructor(Class<T> type, Object... args) { return null; }
            }
            """)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);

    HintResult result =
        compute(testFile("src/test/java/com/acme/CalcTest.java"), "invokeConstructor(Calc.class");

    assertNotNull("ConstructorUtils.invokeConstructor is a shape the rewrite recognizes", result);
    assertTrue(result.label(), result.label().contains("Calc"));
  }

  public void testTheFixIsLazyAndCarriesNoPrecomputedEdits() throws Exception {
    // LazyReflectionFix only keeps the label computed when the hint was shown; unlike the old
    // ApplyFileEditsFix(info, path, newTexts, label) it has no field that could go stale between
    // the hint firing and the fix being applied.
    Field[] fields = LazyReflectionFix.class.getDeclaredFields();
    assertEquals(
        "LazyReflectionFix.class.getDeclaredFields(): " + java.util.Arrays.toString(fields),
        1,
        fields.length);
    assertEquals(String.class, fields[0].getType());
  }

  public void testAFileWithoutReflectionMarkersIsNeverParsed() throws Exception {
    HintTest.create()
        .input(
            "src/test/java/com/acme/CalcTest.java",
            """
            package com.acme;
            class CalcTest {
              Widget widget = new Widget();
              int test() { return widget.getFoo(); }
              static class Widget { String getFoo() { return "x"; } }
            }
            """);
    FileObject file = testFile("src/test/java/com/acme/CalcTest.java");
    int before = ReflectionHint.parseCount;

    HintResult result = compute(file, "widget.getFoo()");

    assertNull(result);
    assertEquals(
        "a file with no reflection marker must never reach the Eclipse parser",
        before,
        ReflectionHint.parseCount);
  }

  public void testAFileWithoutReflectionMarkersSkipsTheProjectCheck() throws Exception {
    HintTest.create()
        .input(
            "src/test/java/com/acme/CalcTest.java",
            """
            package com.acme;
            class CalcTest {
              Widget widget = new Widget();
              int test() { return widget.getFoo(); }
              static class Widget { String getFoo() { return "x"; } }
            }
            """);
    FileObject file = testFile("src/test/java/com/acme/CalcTest.java");
    int before = GlassBoxProject.inTestsChecks.get();

    compute(file, "widget.getFoo()");

    assertEquals(
        "the classpath and policy lookups come after the cheap text checks",
        before,
        GlassBoxProject.inTestsChecks.get());
  }

  public void testTwoReflectiveCallsInOneFileShareOneParse() throws Exception {
    String test =
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 3);
            ReflectionTestUtils.setField(calc, "state", 4);
          }
        }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", test)
        .input("src/test/java/org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);
    FileObject file = testFile("src/test/java/com/acme/CalcTest.java");
    int before = ReflectionHint.parseCount;

    HintResult first = compute(file, "setField(calc, \"state\", 3)");
    HintResult second = compute(file, "setField(calc, \"state\", 4)");
    HintResult third = compute(file, "setField(calc, \"state\", 3)");

    assertNotNull(first);
    assertNotNull(second);
    assertNotNull(third);
    assertEquals(
        "triggers on the same unchanged text must share one Eclipse parse",
        before + 1,
        ReflectionHint.parseCount);
    // The shared parse must not share the edits: every result opens Calc.state exactly once.
    for (HintResult result : List.of(first, second, third)) {
      assertEquals(1, count(newTextOf(result, "Calc.java"), "@GlassBox"));
    }
  }

  public void testTriggersOnOneFileParseTheOpenedMainFileOnce() throws Exception {
    String test =
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 3);
            ReflectionTestUtils.setField(calc, "state", 4);
          }
        }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", test)
        .input("src/test/java/org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);
    FileObject file = testFile("src/test/java/com/acme/CalcTest.java");
    int before = StandaloneProject.declaringFileParses;

    HintResult first = compute(file, "setField(calc, \"state\", 3)");
    HintResult second = compute(file, "setField(calc, \"state\", 4)");
    HintResult third = compute(file, "setField(calc, \"state\", 3)");

    assertEquals(
        "the main file the fixes open is parsed once, not once per trigger",
        before + 1,
        StandaloneProject.declaringFileParses);
    // Each fix keeps its own edits on the shared parse: every result opens Calc.state once.
    for (HintResult result : List.of(first, second, third)) {
      assertEquals(1, count(newTextOf(result, "Calc.java"), "@GlassBox"));
    }
  }

  public void testComputationsOnOneParseTakeTurns() throws Exception {
    String test =
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 3);
            ReflectionTestUtils.setField(calc, "state", 4);
          }
        }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", test)
        .input("src/test/java/org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);
    FileObject file = testFile("src/test/java/com/acme/CalcTest.java");
    CountDownLatch holding = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicBoolean first = new AtomicBoolean(true);
    ReflectionHint.insideLock =
        () -> {
          if (first.getAndSet(false)) {
            holding.countDown();
            await(release);
          }
        };
    try {
      JavaSource.forFileObject(file)
          .runUserActionTask(
              controller -> {
                controller.toPhase(JavaSource.Phase.RESOLVED);
                Thread holder = computing(controller, test, "setField(calc, \"state\", 3)");
                holder.start();
                await(holding);
                Thread waiter = computing(controller, test, "setField(calc, \"state\", 4)");
                waiter.start();
                // The waiter can only end up BLOCKED on the monitor of the parse the holder is in;
                // without the lock it runs through to TERMINATED.
                while (waiter.getState() != Thread.State.BLOCKED
                    && waiter.getState() != Thread.State.TERMINATED) {
                  Thread.onSpinWait();
                }
                assertEquals(Thread.State.BLOCKED, waiter.getState());
                release.countDown();
                holder.join();
                waiter.join();
              },
              true);
    } finally {
      release.countDown();
      ReflectionHint.insideLock = () -> {};
    }
  }

  private static Thread computing(CompilationInfo info, String source, String marker) {
    int offset = source.indexOf(marker);
    TreePath path = info.getTreeUtilities().pathFor(offset + 1);
    while (path != null && !(path.getLeaf() instanceof MethodInvocationTree)) {
      path = path.getParentPath();
    }
    TreePath call = path;
    return new Thread(() -> ReflectionHint.compute(info, call));
  }

  private static void await(CountDownLatch latch) {
    try {
      latch.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  public void testTheCacheDropsTheParseOfADeletedFile() throws Exception {
    String test =
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class %s {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 3);
          }
        }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/FirstTest.java", test.formatted("FirstTest"))
        .input("src/test/java/com/acme/SecondTest.java", test.formatted("SecondTest"))
        .input("src/test/java/org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);
    FileObject first = testFile("src/test/java/com/acme/FirstTest.java");
    FileObject second = testFile("src/test/java/com/acme/SecondTest.java");

    assertNotNull(compute(first, "setField(calc"));
    assertTrue(ReflectionHint.cached(first));
    first.delete();
    assertNotNull(compute(second, "setField(calc"));

    assertFalse("the parse of a deleted file must not stay cached", ReflectionHint.cached(first));
    assertTrue(ReflectionHint.cached(second));
  }

  public void testAReflectiveCallOnAFieldThatDoesNotExistOffersNothing() throws Exception {
    String test =
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "missing", 3);
          }
        }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/CalcTest.java", test)
        .input("src/test/java/org/springframework/test/util/ReflectionTestUtils.java", SPRING)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", ANNOTATIONS);

    assertNull(compute(testFile("src/test/java/com/acme/CalcTest.java"), "setField(calc"));
  }

  /**
   * The {@link FileObject} of a file {@code HintTest.input} wrote: under {@code
   * <getWorkDir()>/src}, the source root {@code HintTest} itself creates.
   */
  private FileObject testFile(String fileName) throws Exception {
    File file = new File(new File(getWorkDir(), "src"), fileName);
    FileUtil.refreshFor(file.getParentFile());
    FileObject fileObject = FileUtil.toFileObject(FileUtil.normalizeFile(file));
    assertNotNull("no FileObject for " + file, fileObject);
    return fileObject;
  }

  /**
   * Runs {@link ReflectionHint#compute} directly on a real {@code CompilationInfo}/{@code
   * TreePath}, the way the javadoc of {@code ReflectionHint.compute} says a test may.
   */
  private static HintResult compute(FileObject file, String marker) throws Exception {
    String source = file.asText("UTF-8");
    int offset = source.indexOf(marker);
    assertTrue("marker not found: " + marker, offset >= 0);
    HintResult[] result = new HintResult[1];
    JavaSource.forFileObject(file)
        .runUserActionTask(
            controller -> {
              controller.toPhase(JavaSource.Phase.RESOLVED);
              TreePath path = controller.getTreeUtilities().pathFor(offset + 1);
              while (path != null && !(path.getLeaf() instanceof MethodInvocationTree)) {
                path = path.getParentPath();
              }
              result[0] = ReflectionHint.compute(controller, path);
            },
            true);
    return result[0];
  }

  private static String newTextOf(HintResult result, String fileName) {
    return result.newTexts().entrySet().stream()
        .filter(entry -> entry.getKey().getNameExt().equals(fileName))
        .findFirst()
        .orElseThrow()
        .getValue();
  }

  private static int count(String text, String needle) {
    return text.split(java.util.regex.Pattern.quote(needle), -1).length - 1;
  }
}
