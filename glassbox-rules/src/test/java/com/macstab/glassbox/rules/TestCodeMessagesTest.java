/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class TestCodeMessagesTest {

  @Test
  void anInheritedOnlyPatternNamesTheSuperclassWhenItIsKnown() {
    assertThat(TestCodeMessages.patternMatchesInheritedOnly("fields", "x", "Client", "Base"))
        .isEqualTo(
            "fields pattern \"x\" matches only members of Base, a superclass of Client;"
                + " add inherited = true");
  }

  @Test
  void anInheritedOnlyPatternStaysGenericWhenTheSuperclassIsUnknown() {
    assertThat(TestCodeMessages.patternMatchesInheritedOnly("fields", "x", "Client", null))
        .isEqualTo(
            "fields pattern \"x\" matches only members of a superclass of Client;"
                + " add inherited = true");
  }

  @Test
  void aMessageIsFormattedLikeEveryOtherDiagnostic() {
    assertThat(TestCodeMessages.format(RuleId.GB0103, "CalcTest", TestCodeMessages.needsTarget()))
        .isEqualTo(
            "[GB0103] CalcTest: @GlassBoxFor on a test class needs type = X.class or"
                + " typeName = \"...\"");
  }

  @Test
  void theExplanationsNameWhatIsWrongAndHowToFixIt() {
    assertThat(TestCodeMessages.literal("typeName"))
        .isEqualTo(
            "typeName must be a literal: GlassBox reads the declarations before the tests compile");
    assertThat(TestCodeMessages.declaredType())
        .isEqualTo("@GlassBoxFor needs the declared type; write the type instead of var");
    assertThat(TestCodeMessages.notAClassType("int"))
        .isEqualTo("@GlassBoxFor opens classes; int is not a class type");
    assertThat(TestCodeMessages.jdkClass("java.lang.String"))
        .isEqualTo("java.lang.String is a JDK class; JDK classes cannot be opened");
    assertThat(TestCodeMessages.compiledWithTests("a.Helper"))
        .isEqualTo(
            "a.Helper is compiled together with the tests; @GlassBoxFor opens library classes");
    assertThat(TestCodeMessages.viaModuleImport("a.Client"))
        .isEqualTo(
            "a.Client is visible only through an import module declaration, which GlassBox cannot"
                + " read before the tests compile; import the type by name");
    assertThat(TestCodeMessages.belongsToProject("a.Calc"))
        .isEqualTo("a.Calc belongs to this project; open it with @GlassBox in the main code");
    assertThat(TestCodeMessages.annotationType("a.Marker"))
        .isEqualTo("a.Marker is an annotation type; annotation types cannot be opened");
    assertThat(TestCodeMessages.localOrAnonymous("a.Calc$1"))
        .isEqualTo("a.Calc$1 is a local or anonymous class; these cannot be opened");
    assertThat(TestCodeMessages.notOnClasspath("a.Gone"))
        .isEqualTo("a.Gone is not on the test classpath");
    assertThat(TestCodeMessages.patternMatchesNothing("fields", "x*", "a.Client"))
        .isEqualTo("fields pattern \"x*\" matches nothing in a.Client");
  }
}
