/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.net.URL;
import java.util.Map;

import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;

/** The declaration checks of the build as NetBeans hints, through the real hints engine. */
public class DeclarationHintTest extends NbTestCase {

  private static final String GLASSBOX =
      """
      package com.macstab.glassbox;
      public @interface GlassBox { String value() default ""; }
      """;

  private static final String GLASSBOX_FOR =
      """
      package com.macstab.glassbox.api;
      public @interface GlassBoxFor {
        Class<?> type() default void.class;
        String typeName() default "";
        String[] methods() default {};
        String[] fields() default {};
      }
      """;

  public DeclarationHintTest(String name) {
    super(name);
  }

  public void testGlassBoxInMainCodeIsCheckedWithTheRulesOfTheBuild() throws Exception {
    String color =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        enum Color { RED; @GlassBox private Color() {} }
        """;

    HintTest.create()
        .input("src/main/java/com/acme/Color.java", color)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class)
        .assertWarnings(
            Positions.span(color, "@GlassBox")
                + ":error:[GB0101] enum constructors cannot be opened; the JVM forbids creating"
                + " enums");
  }

  public void testOpenedMembersAreMarkedLikeIntelliJsGutterIcons() throws Exception {
    String calc =
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Calc { @GlassBox("reset per test") private int state; }
        """;

    HintTest.create()
        .input("src/main/java/com/acme/Calc.java", calc)
        .input("src/main/java/com/macstab/glassbox/GlassBox.java", GLASSBOX)
        .run(DeclarationHint.class)
        .assertWarnings(
            Positions.span(calc, "state") + ":hint:Opened for tests by @GlassBox: reset per test");
  }

  public void testGlassBoxForInTestCodeIsCheckedAgainstTheTarget() throws Exception {
    HintTest.create(); // bootstraps the filesystem FileUtil.toFileObject needs
    URL library =
        LibraryJar.compile(
            getWorkDir().toPath(),
            Map.of(
                "com/acme/sdk/Client.java",
                "package com.acme.sdk; public class Client { private void reset() {} }"));
    String test =
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(methods = "reset") Client fine;
          @GlassBoxFor(methods = "missing") Client wrong;
        }
        """;

    HintTest.create()
        .classpath(library)
        .input("src/test/java/com/acme/ClientTest.java", test)
        .input("src/test/java/com/macstab/glassbox/api/GlassBoxFor.java", GLASSBOX_FOR)
        .run(DeclarationHint.class)
        .assertWarnings(
            Positions.span(test, "@GlassBoxFor(methods = \"missing\")")
                + ":error:[GB0203] methods pattern \"missing\" matches nothing in Client");
  }
}
