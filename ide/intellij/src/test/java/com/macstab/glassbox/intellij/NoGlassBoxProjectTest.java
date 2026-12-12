/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

/**
 * A project without GlassBox on its classpath: the plugin offers no fix and reports no reflection
 * there, where they could only add noise (and an annotation that does not resolve).
 */
public class NoGlassBoxProjectTest extends GlassBoxTestCase {

  @Override
  protected boolean usesGlassBox() {
    return false;
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package com.acme;
        public class Calc {
          private int state;
        }
        """);
    myFixture.addClass(
        """
        package org.springframework.test.util;
        public abstract class ReflectionTestUtils {
          public static void setField(Object target, String name, Object value) {}
        }
        """);
  }

  public void testAnAccessErrorGetsNoOpenFix() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          int use(Calc calc) { return calc.state; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");
    moveCaretTo("state;");

    assertEquals(List.of("state"), accessErrors());
    assertFalse(
        myFixture.getAvailableIntentions().stream()
            .map(action -> action.getText())
            .toList()
            .toString(),
        hasIntention("Open '"));
  }

  public void testReflectionIsNeitherReportedNorOfferedForRewrite() {
    myFixture.enableInspections(new ReflectionInspection());
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        import org.springframework.test.util.ReflectionTestUtils;
        class CalcTest {
          void test(Calc calc) {
            ReflectionTestUtils.setField(calc, "state", 1);
          }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");
    moveCaretTo("setField");

    assertTrue(
        myFixture.doHighlighting().stream()
            .noneMatch(info ->
                info.getDescription() != null
                    && info.getDescription().startsWith("Reflective access")));
    assertFalse(hasIntention("Replace reflection"));
  }

  public void testCompletionOffersNoOpeningOfMembers() {
    myFixture.addFileToProject(
        "test/com/acme/CalcTest.java",
        """
        package com.acme;
        class CalcTest {
          int use(Calc calc) { return calc.sta }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CalcTest.java");
    int caret =
        myFixture.getEditor().getDocument().getText().indexOf("calc.sta }") + "calc.sta".length();
    myFixture.getEditor().getCaretModel().moveToOffset(caret);

    myFixture.completeBasic();

    List<String> lookup = myFixture.getLookupElementStrings();
    assertTrue(String.valueOf(lookup), lookup == null || !lookup.contains("state"));
    // A single candidate would have been inserted without showing a list.
    assertFalse(myFixture.getEditor().getDocument().getText().contains("calc.state"));
  }
}
