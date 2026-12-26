/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;

/** A {@code @GlassBox} on a record component opens the private field the record keeps it in. */
public class RecordComponentTest extends GlassBoxTestCase {

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(new DeclarationInspection());
  }

  public void testAValidDeclarationHasNoProblem() {
    assertEquals(List.of(), problems("public record Point(@GlassBox(\"why\") int x) {}"));
  }

  public void testADeclarationIsCheckedAsTheRecordsPrivateField() {
    List<String> problems = problems("public record Point(@GlassBox(\"\") int x) {}");
    assertEquals(problems.toString(), 1, problems.size());
    assertTrue(problems.toString(), problems.get(0).startsWith("[GB0112] com.acme.Point.x: "));
  }

  public void testItGetsTheOpenedGutterIcon() {
    problems("public record Point(@GlassBox(\"why\") int x) {}");
    List<String> tooltips =
        myFixture.findAllGutters().stream().map(GutterMark::getTooltipText).toList();
    assertTrue(tooltips.toString(), tooltips.contains("Opened for tests by @GlassBox: why"));
  }

  private List<String> problems(String declaration) {
    myFixture.addFileToProject(
        "com/acme/Point.java",
        "package com.acme;\nimport com.macstab.glassbox.GlassBox;\n" + declaration + "\n");
    myFixture.configureFromTempProjectFile("com/acme/Point.java");
    return myFixture.doHighlighting().stream()
        .map(HighlightInfo::getDescription)
        .filter(description -> description != null && description.startsWith("[GB"))
        .toList();
  }
}
