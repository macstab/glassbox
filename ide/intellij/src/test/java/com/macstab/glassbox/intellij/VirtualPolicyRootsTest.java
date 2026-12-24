/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

/**
 * The test source roots of a policy found on the virtual file system: the build writes them
 * relative to the project directory, as {@code PolicyFiles} resolves them on disk.
 */
public class VirtualPolicyRootsTest extends GlassBoxTestCase {

  private static final String CALC_TEST =
      """
      package com.acme.other;
      class CalcTest { int use(com.acme.Calc calc) { return calc.state; } }
      """;

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc { @GlassBox("why") private int state; }
        """);
  }

  public void testAFileBelowARelativeTestSourceRootIsTestCode() {
    policy("{\"testSourceRoots\": [\"test\"]}");
    assertEquals(List.of(), accessErrors("test/com/acme/other/CalcTest.java", CALC_TEST));
  }

  public void testAFileOutsideTheTestSourceRootsIsNoTestCode() {
    policy("{\"testSourceRoots\": [\"other/../elsewhere\"]}");
    assertEquals(List.of("state"), accessErrors("test/com/acme/other/CalcTest.java", CALC_TEST));
  }
}
