/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.io.File;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

import org.netbeans.api.java.source.JavaSource;
import org.netbeans.api.java.source.WorkingCopy;
import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.spiimpl.JavaFixImpl;
import org.netbeans.modules.java.hints.test.api.HintTest;
import org.netbeans.spi.java.hints.JavaFix;
import org.openide.filesystems.FileObject;
import org.openide.filesystems.FileUtil;

import com.sun.source.tree.Tree;
import com.sun.source.util.TreePath;

/**
 * The lazy fixes applied the way the hints engine applies a chosen fix: {@code performRewrite} in a
 * modification task of the file the hint ran in. ({@code HintTest}'s own {@code applyFix} first
 * writes to the editor preferences, which fails outside a running IDE.)
 */
public class LazyFixesTest extends NbTestCase {

  private static final String GLASSBOX =
      """
      package com.macstab.glassbox;
      public @interface GlassBox { String value() default ""; }
      """;

  private static final String GLASSBOX_AUDIT =
      """
      package com.macstab.glassbox;
      public @interface GlassBoxAudit { int risk() default 0; String ticket() default ""; }
      """;

  private static final String CALC =
      """
      package com.acme;
      public class Calc {
        private int state;
      }
      """;

  public LazyFixesTest(String name) {
    super(name);
  }

  public void testTheAuditFixWritesTheAudit() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc {
          @GlassBox("why") private int state;
        }
        """;
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT);
    FileObject file = sourceFile("src/main/java/com/acme/Calc.java");

    perform(file, "state;", Tree.Kind.VARIABLE, LazyAuditFix::new);

    assertTrue(
        file.asText(),
        file.asText()
            .contains(
                "@GlassBoxAudit(risk = GlassBoxAudit.LOW, ticket = \"\")"
                    + " @GlassBox(\"why\") private int state;"));
  }

  public void testTheAuditFixLeavesAnElementThatHasOneAlone() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        import com.macstab.glassbox.GlassBoxAudit;
        class Calc {
          @GlassBoxAudit(risk = 2) @GlassBox("why") private int state;
        }
        """;
    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input("src/main/java/com/macstab/glassbox/GlassBoxAudit.java", GLASSBOX_AUDIT);
    FileObject file = sourceFile("src/main/java/com/acme/Calc.java");

    perform(file, "state;", Tree.Kind.VARIABLE, LazyAuditFix::new);

    assertEquals(calc, file.asText());
  }

  public void testTheOpenFixOpensTheMemberInTheMainCode() throws Exception {
    String test =
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.state; }
        }
        """;
    HintTest.create()
        .input("src/test/java/com/acme/other/CalcTest.java", test, false)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        // run() installs the classpaths javac needs to see the access error, as in the IDE.
        .run(OpenForTests.class);
    FileObject file = sourceFile("src/test/java/com/acme/other/CalcTest.java");
    FileObject calc = sourceFile("src/main/java/com/acme/Calc.java");

    perform(
        file,
        "calc.state",
        Tree.Kind.MEMBER_SELECT,
        (copy, path) -> new LazyOpenFix(copy, path, "Open 'Calc.state' for tests", 0));

    assertTrue(calc.asText(), calc.asText().contains("@GlassBox(\"\") private int state;"));
    assertEquals(test, file.asText());
  }

  public void testTheOpenFixDeclaresALibraryMemberOnTheTestClass() throws Exception {
    HintTest hint = HintTest.create(); // also bootstraps the filesystem FileUtil.toFileObject needs
    URL library =
        LibraryJar.compile(
            getWorkDir().toPath(),
            Map.of(
                "com/acme/sdk/Client.java",
                """
                package com.acme.sdk;
                public class Client {
                  public Client() {}
                  private void reset() {}
                }
                """));
    String test =
        """
        package com.acme;
        import com.acme.sdk.Client;
        class ClientTest {
          Client client = new Client();
          void use() { client.reset(); }
        }
        """;
    hint.classpath(library)
        .input("src/test/java/com/acme/ClientTest.java", test, false)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .input(
            "src/main/java/com/macstab/glassbox/api/GlassBoxFor.java",
            """
            package com.macstab.glassbox.api;
            public @interface GlassBoxFor {
              Class<?> type() default void.class;
              String[] methods() default {};
              String reason() default "";
            }
            """)
        .run(OpenForTests.class);
    FileObject file = sourceFile("src/test/java/com/acme/ClientTest.java");

    perform(
        file,
        "client.reset",
        Tree.Kind.MEMBER_SELECT,
        (copy, path) -> new LazyOpenFix(copy, path, "Open 'Client.reset()'", 0));

    assertTrue(
        file.asText(), file.asText().contains("@GlassBoxFor(methods = \"reset\", reason = \"\")"));
  }

  public void testTheReflectionFixRewritesTheCall() throws Exception {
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
        .input(
            "src/test/java/org/springframework/test/util/ReflectionTestUtils.java",
            """
            package org.springframework.test.util;
            public abstract class ReflectionTestUtils {
              public static void setField(Object target, String name, Object value) {}
            }
            """)
        .input("src/main/java/com/acme/Calc.java", CALC)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX);
    FileObject file = sourceFile("src/test/java/com/acme/CalcTest.java");

    perform(
        file,
        "ReflectionTestUtils.setField",
        Tree.Kind.METHOD_INVOCATION,
        (copy, path) -> new LazyReflectionFix(copy, path, "Replace reflection"));

    assertTrue(file.asText(), file.asText().contains("calc.state = 3;"));
  }

  /** Runs the fix's {@code performRewrite} on the tree of {@code kind} at {@code marker}. */
  private static void perform(
      FileObject file,
      String marker,
      Tree.Kind kind,
      BiFunction<WorkingCopy, TreePath, JavaFix> fixAt)
      throws Exception {
    int offset = file.asText().indexOf(marker);
    assertTrue("marker not found: " + marker, offset >= 0);
    JavaSource.forFileObject(file)
        .runModificationTask(copy -> {
          copy.toPhase(JavaSource.Phase.RESOLVED);
          TreePath path = copy.getTreeUtilities().pathFor(offset + 1);
          while (path.getLeaf().getKind() != kind) {
            path = path.getParentPath();
          }
          JavaFix fix = fixAt.apply(copy, path);
          JavaFixImpl.Accessor.INSTANCE.process(
              fix, copy, false, new HashMap<>(), new ArrayList<>());
        })
        .commit();
  }

  private FileObject sourceFile(String fileName) throws Exception {
    File file = new File(new File(getWorkDir(), "src"), fileName);
    FileUtil.refreshFor(file.getParentFile());
    FileObject fileObject = FileUtil.toFileObject(FileUtil.normalizeFile(file));
    assertNotNull("no FileObject for " + file, fileObject);
    return fileObject;
  }
}
