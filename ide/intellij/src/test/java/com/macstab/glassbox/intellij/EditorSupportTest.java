/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.intellij;

import java.util.List;

import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;

/** Completion, gutter icons and the inspections that mirror the build's checks. */
public class EditorSupportTest extends GlassBoxTestCase {

  @Override
  protected boolean usesLibrary() {
    return true;
  }

  @Override
  protected void setUp() throws Exception {
    super.setUp();
    myFixture.addClass(
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        public class Calc {
          @GlassBox("the state is reset per scenario") private int state;
          @GlassBox private void step() {}
          private int hidden;
        }
        """);
  }

  public void testCompletionOffersOpenedMembersOnly() {
    myFixture.addFileToProject(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          void use(com.acme.Calc calc) { calc.<caret> }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/other/CalcTest.java");
    int caret = myFixture.getEditor().getDocument().getText().indexOf("calc. }") + 5;
    myFixture.getEditor().getCaretModel().moveToOffset(caret);

    myFixture.completeBasic();
    var tails = tails();

    // Opened: usable as they are. Not opened: offered too, and marked.
    assertTrue(tails.toString(), tails.get("state").contains("(GlassBox)"));
    assertTrue(tails.toString(), tails.get("step").contains("(GlassBox)"));
    assertTrue(
        tails.toString(),
        tails.get("hidden").contains("not opened: choosing it opens it with @GlassBox"));
  }

  public void testChoosingAMemberThatIsNotOpenedOpensItWithGlassBox() {
    myFixture.addFileToProject(
        "test/com/acme/other/CalcTest.java",
        """
        package com.acme.other;
        class CalcTest {
          int use(com.acme.Calc calc) { return calc.hid; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/other/CalcTest.java");
    int caret =
        myFixture.getEditor().getDocument().getText().indexOf("calc.hid;") + "calc.hid".length();
    myFixture.getEditor().getCaretModel().moveToOffset(caret);

    var items = myFixture.completeBasic();
    if (items != null) {
      myFixture
          .getLookup()
          .setCurrentItem(
              java.util.Arrays.stream(items)
                  .filter(i -> i.getLookupString().equals("hidden"))
                  .findFirst()
                  .orElseThrow());
      myFixture.finishLookup(com.intellij.codeInsight.lookup.Lookup.NORMAL_SELECT_CHAR);
    }

    assertTrue(
        myFixture.getEditor().getDocument().getText(),
        myFixture.getEditor().getDocument().getText().contains("calc.hidden;"));
    String calc = myFixture.findClass("com.acme.Calc").getContainingFile().getText();
    assertTrue(calc, calc.matches("(?s).*@GlassBox\\(\"\"\\)\\s+private int hidden;.*"));
  }

  /** The tail text of every lookup element, by its lookup string. */
  private java.util.Map<String, String> tails() {
    java.util.Map<String, String> tails = new java.util.HashMap<>();
    for (var element : myFixture.getLookupElements()) {
      var presentation =
          com.intellij.codeInsight.lookup.LookupElementPresentation.renderElement(element);
      tails.merge(
          element.getLookupString(),
          String.valueOf(presentation.getTailText()),
          (a, b) -> a + "|" + b);
    }
    return tails;
  }

  public void testCompletionOffersLibraryMembersTheTestClassDeclared() {
    myFixture.addFileToProject(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(methods = "reset") Client client;
          void use() { client.re }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/ClientTest.java");
    int caret =
        myFixture.getEditor().getDocument().getText().indexOf("client.re }") + "client.re".length();
    myFixture.getEditor().getCaretModel().moveToOffset(caret);

    myFixture.completeBasic();
    List<String> lookup = myFixture.getLookupElementStrings();

    if (lookup == null) {
      assertTrue(myFixture.getEditor().getDocument().getText().contains("client.reset()"));
      return;
    }
    var tails = tails();
    assertTrue(tails.toString(), tails.get("reset").contains("(GlassBox)"));
    // Not declared: offered as one to open, with @GlassBoxFor, never as usable.
    assertTrue(
        tails.toString(),
        tails.get("retries").contains("not opened: choosing it opens it with @GlassBoxFor"));
  }

  public void testGutterIconOnOpenedElements() {
    myFixture.configureFromTempProjectFile("com/acme/Calc.java");

    List<GutterMark> gutters = myFixture.findAllGutters();
    List<String> tooltips = gutters.stream().map(GutterMark::getTooltipText).toList();

    assertTrue(
        tooltips.toString(),
        tooltips.contains("Opened for tests by @GlassBox: the state is reset per scenario"));
    assertTrue(tooltips.toString(), tooltips.contains("Opened for tests by @GlassBox"));
  }

  public void testAnInvalidOrTestCodeDeclarationGetsNoGutterIcon() {
    myFixture.addFileToProject(
        "com/acme/Color.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        enum Color { RED; @GlassBox("why") private Color() {} }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Color.java");

    List<String> tooltips =
        myFixture.findAllGutters().stream().map(GutterMark::getTooltipText).toList();

    assertFalse(tooltips.toString(), tooltips.stream().anyMatch(t -> t.contains("Color")));
    assertTrue(
        tooltips.toString(), tooltips.stream().noneMatch(t -> t.startsWith("Opened for tests")));
  }

  public void testTheGutterIconAndFindUsagesReachTheTestsThatUseAnOpenedMember() {
    myFixture.addFileToProject(
        "test/com/acme/other/StateTest.java",
        """
        package com.acme.other;
        class StateTest {
          int read(com.acme.Calc calc) { return calc.state; }
          int hidden(com.acme.Calc calc) { return calc.hidden; }
        }
        """);
    com.intellij.psi.PsiClass calc = myFixture.findClass("com.acme.Calc");

    // A private member's use scope is its own file; an opened one is used by the tests too.
    assertEquals(
        List.of("StateTest.java"),
        myFixture.findUsages(calc.findFieldByName("state", false)).stream()
            .map(usage -> usage.getVirtualFile().getName())
            .toList());
    // Not opened: IntelliJ's own rule stays.
    assertTrue(myFixture.findUsages(calc.findFieldByName("hidden", false)).isEmpty());

    myFixture.configureFromTempProjectFile("com/acme/Calc.java");
    var marker =
        myFixture.findAllGutters().stream()
            .filter(
                gutter -> String.valueOf(gutter.getTooltipText()).contains("reset per scenario"))
            .map(gutter ->
                (com.intellij.codeInsight.daemon.LineMarkerInfo.LineMarkerGutterIconRenderer<?>)
                    gutter)
            .findFirst()
            .orElseThrow()
            .getLineMarkerInfo();
    var targets =
        ((com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo<?>) marker)
            .createGotoRelatedItems();
    assertEquals(1, targets.size());
    assertEquals(
        "StateTest.java", targets.iterator().next().getElement().getContainingFile().getName());
  }

  public void testADeclarationThatCannotBeReadOrHasNoClassNameGetsNoGutterIcon() {
    myFixture.addFileToProject(
        "com/acme/Odd.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        class Odd {
          static String why = "x";
          @GlassBox(why) private int unread;
          void local() {
            class Local { @GlassBox("why") private int inLocal; }
          }
        }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Odd.java");

    List<String> tooltips =
        myFixture.findAllGutters().stream().map(GutterMark::getTooltipText).toList();

    assertTrue(
        tooltips.toString(), tooltips.stream().noneMatch(t -> t.startsWith("Opened for tests")));
  }

  public void testChoosingALibraryMemberThatIsNotDeclaredDeclaresIt() {
    myFixture.addFileToProject(
        "test/com/acme/ClientTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class ClientTest {
          @GlassBoxFor(methods = "reset", reason = "r") Client client;
          int use() { return client.retr; }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/ClientTest.java");
    moveCaretTo("retr;");
    myFixture
        .getEditor()
        .getCaretModel()
        .moveToOffset(
            myFixture.getEditor().getDocument().getText().indexOf("retr;") + "retr".length());

    var items = myFixture.completeBasic();
    if (items != null) {
      myFixture
          .getLookup()
          .setCurrentItem(
              java.util.Arrays.stream(items)
                  .filter(i -> i.getLookupString().equals("retries"))
                  .findFirst()
                  .orElseThrow());
      myFixture.finishLookup(com.intellij.codeInsight.lookup.Lookup.NORMAL_SELECT_CHAR);
    }

    String text = myFixture.getEditor().getDocument().getText().replaceAll("\\s+", " ");
    assertTrue(text, text.contains("return client.retries;"));
    assertTrue(
        text,
        text.contains(
            "@GlassBoxFor(methods = \"reset\", fields = \"retries\", reason = \"r\") Client client;"));
  }

  public void testDeclarationProblemsShowWithTheirRuleIds() {
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.addFileToProject(
        "com/acme/Color.java",
        """
        package com.acme;
        import com.macstab.glassbox.GlassBox;
        enum Color { RED; @GlassBox Color() {} }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Color.java");

    List<String> problems = messages(myFixture.doHighlighting(HighlightSeverity.ERROR));

    assertTrue(problems.toString(), problems.stream().anyMatch(m -> m.startsWith("[GB0101]")));
  }

  public void testGlassBoxForPatternsAreChecked() {
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.addFileToProject(
        "test/com/acme/TypoTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class TypoTest {
          @GlassBoxFor(methods = "rest") Client client;
          @GlassBoxFor String text;
          void local() { @GlassBoxFor var inferred = new Client(); }
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/TypoTest.java");

    List<String> problems = messages(myFixture.doHighlighting(HighlightSeverity.ERROR));

    assertTrue(
        problems.toString(),
        problems.contains(
            "[GB0203] com.acme.TypoTest.client: methods pattern \"rest\" matches nothing in Client"));
    assertTrue(
        problems.toString(),
        problems.contains(
            "[GB0204] com.acme.TypoTest.text: java.lang.String is a JDK class; JDK classes cannot be opened"));
    assertTrue(
        problems.toString(),
        problems.contains(
            "[GB0204] com.acme.TypoTest.inferred: @GlassBoxFor needs the declared type; write the type instead of var"));
  }

  public void testAConstructorsPatternThatMatchesNoOwnConstructorIsReported() {
    myFixture.enableInspections(new DeclarationInspection());
    myFixture.addClass("package com.acme; public class Plain { private int state; }");
    myFixture.addClass("package com.acme; public record Point(int x, String name) {}");
    myFixture.addClass("package com.acme; public interface Shape {}");
    myFixture.addClass("package com.acme; public enum Mode { FAST; }");
    myFixture.addClass(
        "package com.acme; public class Special extends com.acme.sdk.Client { Special(long id) {} }");
    myFixture.addFileToProject(
        "test/com/acme/CtorTest.java",
        """
        package com.acme;
        import com.acme.sdk.Client;
        import com.macstab.glassbox.api.GlassBoxFor;
        class CtorTest {
          @GlassBoxFor(constructors = {"[(]int[)]", "[(]java.lang.String[)]", "[(][)]"}) Client client;
          @GlassBoxFor(constructors = "[(][)]") Plain plain;
          @GlassBoxFor(constructors = "[(]int[)]") Plain wrong;
          @GlassBoxFor(constructors = "[(]int, java.lang.String[)]") Point point;
          @GlassBoxFor(constructors = "[(][)]") Shape shape;
          @GlassBoxFor(constructors = "[(][)]") Mode mode;
          @GlassBoxFor(constructors = "[(][)]", inherited = true) Special special;
        }
        """);
    myFixture.configureFromTempProjectFile("test/com/acme/CtorTest.java");

    List<String> problems =
        messages(myFixture.doHighlighting(HighlightSeverity.ERROR)).stream()
            .filter(message -> !message.startsWith("[GB0112]"))
            .toList();

    assertEquals(
        List.of(
            "[GB0203] com.acme.CtorTest.client: constructors pattern \"[(]int[)]\" matches nothing in Client",
            "[GB0203] com.acme.CtorTest.wrong: constructors pattern \"[(]int[)]\" matches nothing in Plain",
            "[GB0203] com.acme.CtorTest.shape: constructors pattern \"[(][)]\" matches nothing in Shape",
            "[GB0203] com.acme.CtorTest.mode: constructors pattern \"[(][)]\" matches nothing in Mode",
            "[GB0203] com.acme.CtorTest.special: constructors pattern \"[(][)]\" matches nothing in Special"),
        problems);
  }

  public void testTheTestApiIsAnErrorInMainCode() {
    myFixture.enableInspections(new TestApiInMainInspection());
    myFixture.addFileToProject(
        "com/acme/Shop.java",
        """
        package com.acme;
        import com.macstab.glassbox.api.GlassBoxFor;
        class Shop { @GlassBoxFor Object misplaced; }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Shop.java");

    List<String> problems = messages(myFixture.doHighlighting(HighlightSeverity.ERROR));

    assertTrue(
        problems.toString(),
        problems.contains(
            "[GB0212] com.macstab.glassbox.api.GlassBoxFor: is GlassBox's test API; use it in test"
                + " code only, main code ships with the product"));
  }

  public void testTheTestApiInMainCodeFollowsThePolicySeverity() {
    myFixture.enableInspections(new TestApiInMainInspection());
    policy("{\"severities\": {\"GB0212\": \"WARN\"}}");
    myFixture.addFileToProject(
        "com/acme/Shop.java",
        """
        package com.acme;
        import com.macstab.glassbox.api.GlassBoxFor;
        class Shop { @GlassBoxFor Object misplaced; }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Shop.java");

    assertTrue(messages(myFixture.doHighlighting(HighlightSeverity.ERROR)).isEmpty());
    assertTrue(
        messages(myFixture.doHighlighting(HighlightSeverity.WARNING)).stream()
            .anyMatch(message -> message.startsWith("[GB0212]")));
  }

  public void testTheTestApiInMainCodeIsSilentWhenThePolicySwitchesItOff() {
    myFixture.enableInspections(new TestApiInMainInspection());
    policy("{\"severities\": {\"GB0212\": \"NONE\"}}");
    myFixture.addFileToProject(
        "com/acme/Shop.java",
        """
        package com.acme;
        import com.macstab.glassbox.api.GlassBoxFor;
        class Shop { @GlassBoxFor Object misplaced; }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Shop.java");

    assertTrue(
        messages(myFixture.doHighlighting(HighlightSeverity.WARNING)).stream()
            .noneMatch(message -> message.startsWith("[GB0212]")));
  }

  public void testANestedTypeOfTheTestApiCountsOnceAndAConstantCountsForItsType() {
    myFixture.enableInspections(new TestApiInMainInspection());
    myFixture.addFileToProject(
        "com/acme/Shop.java",
        """
        package com.acme;
        class Shop {
          com.macstab.glassbox.api.GlassBoxFor.List nested;
          Object read = com.macstab.glassbox.api.Access.READ;
        }
        """);
    myFixture.configureFromTempProjectFile("com/acme/Shop.java");

    List<String> problems = messages(myFixture.doHighlighting(HighlightSeverity.ERROR));

    assertEquals(
        problems.toString(),
        java.util.Set.of(
            "[GB0212] com.macstab.glassbox.api.GlassBoxFor.List: " + TEST_API,
            "[GB0212] com.macstab.glassbox.api.Access: " + TEST_API),
        java.util.Set.copyOf(problems.stream().filter(p -> p.startsWith("[GB0212]")).toList()));
    assertEquals(
        problems.toString(), 2, problems.stream().filter(p -> p.startsWith("[GB0212]")).count());
  }

  public void testTheTestApiInspectionSkipsCodeOutsideTheSources() {
    var file =
        com.intellij.psi.PsiFileFactory.getInstance(getProject())
            .createFileFromText(
                "Shop.java",
                com.intellij.lang.java.JavaLanguage.INSTANCE,
                "class Shop { com.macstab.glassbox.api.GlassBoxFor misplaced; }");
    var holder =
        new com.intellij.codeInspection.ProblemsHolder(
            com.intellij.codeInspection.InspectionManager.getInstance(getProject()), file, false);

    assertSame(
        com.intellij.psi.PsiElementVisitor.EMPTY_VISITOR,
        new TestApiInMainInspection().buildVisitor(holder, false));
  }

  private static final String TEST_API = com.macstab.glassbox.rules.TestApi.message();

  private static List<String> messages(List<HighlightInfo> infos) {
    return infos.stream().map(HighlightInfo::getDescription).filter(d -> d != null).toList();
  }
}
