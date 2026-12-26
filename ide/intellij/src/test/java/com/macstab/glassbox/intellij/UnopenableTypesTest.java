/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;

/** GB0204 for the types the build cannot open with {@code @GlassBoxFor}. */
public class UnopenableTypesTest extends GlassBoxTestCase {

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(new DeclarationInspection());
  }

  public void testAClassOfTheTestCodeIsReported() {
    myFixture.addFileToProject(
        "test/com/acme/Helper.java", "package com.acme; public class Helper { private int x; }");
    assertEquals(
        List.of(
            "[GB0204] com.acme.HelperTest.target: com.acme.Helper is compiled together with the"
                + " tests; @GlassBoxFor opens library classes"),
        problems("@GlassBoxFor(fields = \"x\", reason = \"r\") Helper target;"));
  }

  public void testAnAnnotationTypeOfTheProjectIsReported() {
    myFixture.addClass("package com.acme; public @interface Marker { String value(); }");
    assertEquals(
        List.of(
            "[GB0204] com.acme.HelperTest.target: com.acme.Marker is an annotation type;"
                + " annotation types cannot be opened"),
        problems("@GlassBoxFor(methods = \"value\", reason = \"r\") Marker target;"));
  }

  public void testAnAnnotationTypeOfALibraryIsReported() {
    assertEquals(
        List.of(
            "[GB0204] com.acme.HelperTest.target: com.acme.sdk.Managed is an annotation type;"
                + " annotation types cannot be opened"),
        problems("@GlassBoxFor(methods = \"value\", reason = \"r\") com.acme.sdk.Managed target;"));
  }

  public void testAClassOfALibraryIsOpenable() {
    assertEquals(
        List.of(),
        problems("@GlassBoxFor(fields = \"retries\", reason = \"r\") com.acme.sdk.Client target;"));
  }

  public void testAPrimitiveClassLiteralIsNotAClassType() {
    assertEquals(
        List.of(
            "[GB0204] com.acme.HelperTest: @GlassBoxFor opens classes; int is not a class type"),
        problemsOfClass("@GlassBoxFor(type = int.class, reason = \"r\")"));
  }

  public void testAnArrayClassLiteralIsNotAClassType() {
    assertEquals(
        List.of(
            "[GB0204] com.acme.HelperTest: @GlassBoxFor opens classes; String[] is not a class"
                + " type"),
        problemsOfClass("@GlassBoxFor(type = String[].class, reason = \"r\")"));
  }

  private List<String> problems(String declaration) {
    return problems("", declaration);
  }

  private List<String> problemsOfClass(String annotation) {
    return problems(annotation, "");
  }

  private List<String> problems(String classAnnotation, String member) {
    String path = "test/com/acme/HelperTest.java";
    myFixture.addFileToProject(
        path,
        """
        package com.acme;
        import com.macstab.glassbox.api.GlassBoxFor;
        %s
        class HelperTest {
          %s
        }
        """
            .formatted(classAnnotation, member));
    myFixture.configureFromTempProjectFile(path);
    return myFixture.doHighlighting().stream()
        .map(HighlightInfo::getDescription)
        .filter(description -> description != null && description.startsWith("[GB"))
        .toList();
  }
}
