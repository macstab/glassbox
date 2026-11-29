/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans.hints;

import java.net.URL;
import java.util.Map;

import org.netbeans.junit.NbTestCase;
import org.netbeans.modules.java.hints.test.api.HintTest;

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
        .run(ReflectionHint.class)
        .findWarning(
            Positions.span(test, "ReflectionTestUtils.setField(client, \"retries\", 3)")
                + ":verifier:Replace reflection with direct access to 'Client.retries' (GlassBox)")
        .assertFixes("Replace reflection with direct access to 'Client.retries' (GlassBox)");
  }
}
