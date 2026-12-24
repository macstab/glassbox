/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;

/** A JDK class is one of a JDK module, as the build decides it, not one of a JDK-like package. */
public class JdkClassTest extends GlassBoxTestCase {

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(new DeclarationInspection());
  }

  public void testALibraryClassInAJavaxPackageIsNoJdkClass() {
    myFixture.addClass("package javax.money; public class Amount { private int cents; }");
    assertEquals(List.of(), problems("javax.money.Amount", "cents"));
  }

  public void testAMemberOfALibraryClassInAJavaxPackageCanBeOpened() {
    myFixture.addClass("package javax.money; public class Amount { private int cents; }");
    myFixture.addFileToProject(
        "test/com/acme/AmountTest.java",
        """
        package com.acme;
        class AmountTest { int use(javax.money.Amount amount) { return amount.cents; } }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/AmountTest.java");
    moveCaretTo("cents;");
    assertTrue(hasIntention("Open 'Amount.cents'"));
  }

  public void testAClassOfAJavaModuleIsAJdkClass() {
    assertEquals(
        List.of(
            "[GB0204] com.acme.AmountTest.amount: java.util.ArrayList is a JDK class; JDK classes"
                + " cannot be opened"),
        problems("java.util.ArrayList", "size"));
  }

  public void testAClassOfAJdkModuleIsAJdkClass() {
    // The test JDK has the java.* modules only: a module of the project stands in for a jdk.* one.
    myFixture.addFileToProject("module-info.java", "module jdk.acme { exports com.acme.sdk2; }");
    myFixture.addClass("package com.acme.sdk2; public class Widget { private int size; }");
    assertEquals(
        List.of(
            "[GB0204] com.acme.AmountTest.amount: com.acme.sdk2.Widget is a JDK class; JDK classes"
                + " cannot be opened"),
        problems("com.acme.sdk2.Widget", "size"));
  }

  public void testAJdkMemberOffersNoOpening() {
    myFixture.addFileToProject(
        "test/com/acme/AmountTest.java",
        """
        package com.acme;
        class AmountTest { int use(java.util.ArrayList<?> list) { return list.size; } }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/AmountTest.java");
    moveCaretTo("size;");
    assertFalse(hasIntention("Open "));
  }

  private List<String> problems(String type, String field) {
    String path = "test/com/acme/AmountTest.java";
    myFixture.addFileToProject(
        path,
        """
        package com.acme;
        import com.macstab.glassbox.api.GlassBoxFor;
        class AmountTest {
          @GlassBoxFor(fields = "%s", reason = "r") %s amount;
        }
        """
            .formatted(field, type));
    myFixture.configureFromTempProjectFile(path);
    return myFixture.doHighlighting().stream()
        .map(HighlightInfo::getDescription)
        .filter(description -> description != null && description.startsWith("[GB"))
        .toList();
  }
}
