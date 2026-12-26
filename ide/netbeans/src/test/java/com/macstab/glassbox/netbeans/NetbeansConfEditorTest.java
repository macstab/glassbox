/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class NetbeansConfEditorTest {

  @Test
  void appendsTheAgentWhenThereIsNone() {
    String conf = "netbeans_default_options=\"-J-Xms24m -J-Xmx512m\"\n";

    String result = NetbeansConfEditor.withAgent(conf, "/opt/netbeans/glassbox-javac-agent.jar");

    assertThat(result)
        .isEqualTo(
            "netbeans_default_options=\"-J-Xms24m -J-Xmx512m"
                + " -J-javaagent:/opt/netbeans/glassbox-javac-agent.jar\"\n");
  }

  @Test
  void isIdempotent() {
    String conf = "netbeans_default_options=\"-J-Xms24m\"\n";

    String once = NetbeansConfEditor.withAgent(conf, "/opt/netbeans/glassbox-javac-agent.jar");
    String twice = NetbeansConfEditor.withAgent(once, "/opt/netbeans/glassbox-javac-agent.jar");

    assertThat(twice).isEqualTo(once);
  }

  @Test
  void replacesAnEarlierAgentOptionInPlaceOfAddingASecondOne() {
    String conf =
        "netbeans_default_options=\"-J-Xms24m"
            + " -J-javaagent:/old/path/glassbox-javac-agent-0.0.1.jar -J-Xmx512m\"\n";

    String result = NetbeansConfEditor.withAgent(conf, "/new/path/glassbox-javac-agent.jar");

    assertThat(result)
        .isEqualTo(
            "netbeans_default_options=\"-J-Xms24m -J-Xmx512m"
                + " -J-javaagent:/new/path/glassbox-javac-agent.jar\"\n");
  }

  @Test
  void keepsOtherLinesAndOptionsUntouched() {
    String conf =
        """
        #! /bin/sh
        netbeans_default_userdir="${HOME}/.netbeans/dev"
        netbeans_default_options="-J-Xms24m -J-Dsun.java2d.noddraw=true -J-Xmx512m"
        netbeans_extraclusters=""
        """;

    String result = NetbeansConfEditor.withAgent(conf, "/opt/agent.jar");

    assertThat(result)
        .contains("netbeans_default_userdir=\"${HOME}/.netbeans/dev\"")
        .contains("netbeans_extraclusters=\"\"")
        .contains(
            "netbeans_default_options=\"-J-Xms24m -J-Dsun.java2d.noddraw=true -J-Xmx512m"
                + " -J-javaagent:/opt/agent.jar\"");
  }

  @Test
  void addsTheOptionAloneWhenTheValueWasEmpty() {
    String conf = "netbeans_default_options=\"\"\n";

    String result = NetbeansConfEditor.withAgent(conf, "/opt/agent.jar");

    assertThat(result).isEqualTo("netbeans_default_options=\"-J-javaagent:/opt/agent.jar\"\n");
  }

  @Test
  void rejectsAConfWithoutTheOptionsLine() {
    assertThatThrownBy(() -> NetbeansConfEditor.withAgent("no such line here", "/opt/agent.jar"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void addsTheAgentToTheActiveLineNotToACommentedOne() {
    String conf = "#netbeans_default_options=\"-J-Xmx1g\"\nnetbeans_default_options=\"-J-Xss2m\"\n";

    String result = NetbeansConfEditor.withAgent(conf, "/a/glassbox-javac-agent-1.jar");

    assertThat(result)
        .isEqualTo(
            "#netbeans_default_options=\"-J-Xmx1g\"\n"
                + "netbeans_default_options=\"-J-Xss2m -J-javaagent:/a/glassbox-javac-agent-1.jar\"\n");
  }

  @Test
  void addsTheAgentToTheLastAssignmentWhichIsTheOneTheLauncherUses() {
    String conf =
        "netbeans_default_options=\"-J-Xmx1g\"\n  netbeans_default_options=\"-J-Xss2m\"\n";

    String result = NetbeansConfEditor.withAgent(conf, "/opt/agent.jar");

    assertThat(result)
        .isEqualTo(
            "netbeans_default_options=\"-J-Xmx1g\"\n"
                + "  netbeans_default_options=\"-J-Xss2m -J-javaagent:/opt/agent.jar\"\n");
  }

  @Test
  void rejectsAConfWhoseOnlyOptionsLineIsCommentedOut() {
    assertThatThrownBy(() ->
            NetbeansConfEditor.withAgent(
                "# netbeans_default_options=\"-J-Xmx1g\"\n", "/opt/agent.jar"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void hasAgentReadsOnlyTheActiveLine() {
    assertThat(
            NetbeansConfEditor.hasAgent(
                "#netbeans_default_options=\"-J-javaagent:/opt/glassbox-javac-agent.jar\"\n"
                    + "netbeans_default_options=\"-J-Xss2m\"\n"))
        .isFalse();
  }

  @Test
  void hasAgentTellsWhetherTheOptionIsPresent() {
    assertThat(NetbeansConfEditor.hasAgent("netbeans_default_options=\"-J-Xms24m\"")).isFalse();
    assertThat(
            NetbeansConfEditor.hasAgent(
                "netbeans_default_options=\"-J-javaagent:/opt/glassbox-javac-agent.jar\""))
        .isTrue();
  }

  @Test
  void quotesAPathWithSpacesSoTheLauncherDoesNotSplitIt() {
    String conf = "netbeans_default_options=\"-J-Xms24m\"\n";
    String path = "/Users/dev/Library/Application Support/NetBeans/glassbox-javac-agent.jar";

    String result = NetbeansConfEditor.withAgent(conf, path);

    assertThat(result)
        .isEqualTo("netbeans_default_options=\"-J-Xms24m -J-javaagent:\\\"" + path + "\\\"\"\n");
  }

  @Test
  void hasAgentRecognizesAQuotedPath() {
    String path = "/Users/dev/Library/Application Support/NetBeans/glassbox-javac-agent.jar";
    assertThat(
            NetbeansConfEditor.hasAgent(
                "netbeans_default_options=\"-J-javaagent:\\\"" + path + "\\\"\""))
        .isTrue();
  }

  @Test
  void replacesAQuotedPathWithAnUnquotedOne() {
    String path = "/Users/dev/Library/Application Support/NetBeans/glassbox-javac-agent.jar";
    String conf = "netbeans_default_options=\"-J-javaagent:\\\"" + path + "\\\"\"\n";

    String result = NetbeansConfEditor.withAgent(conf, "/opt/glassbox-javac-agent.jar");

    assertThat(result)
        .isEqualTo("netbeans_default_options=\"-J-javaagent:/opt/glassbox-javac-agent.jar\"\n");
  }

  @Test
  void isIdempotentWithASpacedPath() {
    String conf = "netbeans_default_options=\"-J-Xms24m\"\n";
    String path = "/Users/dev/Library/Application Support/NetBeans/glassbox-javac-agent.jar";

    String once = NetbeansConfEditor.withAgent(conf, path);
    String twice = NetbeansConfEditor.withAgent(once, path);

    assertThat(twice).isEqualTo(once);
  }

  @Test
  void aSingleQuotedValueKeepsItsQuotes() {
    String conf = "netbeans_default_options='-J-Xmx4g -J-Dfoo=bar'\n";

    String result = NetbeansConfEditor.withAgent(conf, "/opt/agent.jar");

    assertThat(result)
        .isEqualTo("netbeans_default_options='-J-Xmx4g -J-Dfoo=bar -J-javaagent:/opt/agent.jar'\n");
  }

  @Test
  void aSingleQuotedValueTakesAPathWithSpacesInPlainDoubleQuotes() {
    String conf = "netbeans_default_options='-J-Xmx4g'\n";
    String path = "/Users/dev/Application Support/glassbox-javac-agent.jar";

    String once = NetbeansConfEditor.withAgent(conf, path);

    assertThat(once)
        .isEqualTo("netbeans_default_options='-J-Xmx4g -J-javaagent:\"" + path + "\"'\n");
    assertThat(NetbeansConfEditor.hasAgent(once)).isTrue();
    assertThat(NetbeansConfEditor.withAgent(once, path)).isEqualTo(once);
  }

  @Test
  void anUnquotedValueIsQuotedAndItsTrailingCommentStays() {
    String conf = "netbeans_default_options=-J-Xmx4g # tuned\n";

    String result = NetbeansConfEditor.withAgent(conf, "/opt/agent.jar");

    assertThat(result)
        .isEqualTo("netbeans_default_options=\"-J-Xmx4g -J-javaagent:/opt/agent.jar\" # tuned\n");
  }

  @Test
  void anEmptyUnquotedValueTakesTheOptionAlone() {
    String result = NetbeansConfEditor.withAgent("netbeans_default_options=\n", "/opt/agent.jar");

    assertThat(result).isEqualTo("netbeans_default_options=\"-J-javaagent:/opt/agent.jar\"\n");
  }

  @Test
  void anExportedAssignmentIsEditedLikeAnyOther() {
    String conf = "export netbeans_default_options=\"-J-Xmx4g\"\n";

    String result = NetbeansConfEditor.withAgent(conf, "/opt/agent.jar");

    assertThat(result)
        .isEqualTo("export netbeans_default_options=\"-J-Xmx4g -J-javaagent:/opt/agent.jar\"\n");
  }

  @Test
  void hasAgentReadsEveryFormOfTheAssignment() {
    String option = "-J-javaagent:/opt/glassbox-javac-agent.jar";

    assertThat(NetbeansConfEditor.hasAgent("netbeans_default_options='" + option + "'")).isTrue();
    assertThat(NetbeansConfEditor.hasAgent("netbeans_default_options=" + option)).isTrue();
    assertThat(NetbeansConfEditor.hasAgent("export netbeans_default_options=\"" + option + "\""))
        .isTrue();
  }

  @Test
  void anAssignmentInAFormThatCannotBeEditedSafelyIsRefusedNotSkipped() {
    String conf =
        "netbeans_default_options=\"-J-Xss2m\"\nnetbeans_default_options=$OTHER_OPTIONS\n";

    assertThatThrownBy(() -> NetbeansConfEditor.withAgent(conf, "/opt/agent.jar"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("netbeans_default_options");
    assertThat(NetbeansConfEditor.hasAgent(conf)).isFalse();
  }

  @Test
  void aPathWithTheActiveQuoteIsRefusedInEveryFormOfTheValue() {
    // The quote would end the value early: what follows would run as shell code.
    String single = "netbeans_default_options='-J-Xmx4g'\n";
    String double_ = "netbeans_default_options=\"-J-Xmx4g\"\n";
    String unquoted = "netbeans_default_options=-J-Xmx4g\n";

    assertThatThrownBy(() -> NetbeansConfEditor.withAgent(single, "/home/o'brien/agent.jar"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("/home/o'brien/agent.jar");
    assertThatThrownBy(() -> NetbeansConfEditor.withAgent(double_, "/home/a\"b/agent.jar"))
        .isInstanceOf(IllegalStateException.class);
    assertThatThrownBy(() -> NetbeansConfEditor.withAgent(unquoted, "/home/a\"b/agent.jar"))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aPathWithOtherShellSyntaxIsRefused() {
    String conf = "netbeans_default_options=\"-J-Xmx4g\"\n";

    for (char special : "'`$;&|<>()*?!#[]{}\n\r".toCharArray()) {
      assertThatThrownBy(() -> NetbeansConfEditor.withAgent(conf, "/home/a" + special + "b.jar"))
          .as("path with %s", special == '\n' || special == '\r' ? "a line break" : special)
          .isInstanceOf(IllegalStateException.class);
    }
  }

  @Test
  void aPathWithoutShellSyntaxIsWrittenAsItIs() {
    String conf = "netbeans_default_options=\"-J-Xmx4g\"\n";

    assertThat(NetbeansConfEditor.withAgent(conf, "C:\\Users\\Zoë Müller\\.glassbox\\agent~1.jar"))
        .isEqualTo(
            "netbeans_default_options=\"-J-Xmx4g -J-javaagent:\\\"C:\\Users\\Zoë Müller"
                + "\\.glassbox\\agent~1.jar\\\"\"\n");
    assertThat(NetbeansConfEditor.withAgent(conf, "/home/dev/a_b-c.d+e,f=g@h%i:j.jar"))
        .contains("-J-javaagent:/home/dev/a_b-c.d+e,f=g@h%i:j.jar");
  }

  @Test
  void aPathWithShellSyntaxIsNotRefusedForAConfWithoutTheOptionsLine() {
    // Nothing is written there, so there is nothing to refuse.
    assertThatThrownBy(() -> NetbeansConfEditor.withAgent("# none\n", "/home/a'b/agent.jar"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void spacesInsideOtherOptionsStayAsTheyWere() {
    String conf = "netbeans_default_options=\"-J-Dmsg=\\\"a  b\\\"  -J-Xss2m\"\n";

    String result = NetbeansConfEditor.withAgent(conf, "/opt/agent.jar");

    assertThat(result)
        .isEqualTo(
            "netbeans_default_options=\"-J-Dmsg=\\\"a  b\\\"  -J-Xss2m"
                + " -J-javaagent:/opt/agent.jar\"\n");
  }

  @Test
  void removingAnEarlierAgentJoinsItsNeighboursWithOneSpace() {
    String agent = "-J-javaagent:/old/glassbox-javac-agent.jar";

    assertThat(
            NetbeansConfEditor.withAgent(
                "netbeans_default_options=\"-J-Da=1  " + agent + "   -J-Db=2\"\n",
                "/new/agent.jar"))
        .isEqualTo("netbeans_default_options=\"-J-Da=1 -J-Db=2 -J-javaagent:/new/agent.jar\"\n");
    assertThat(
            NetbeansConfEditor.withAgent(
                "netbeans_default_options=\"" + agent + "  -J-Db=2\"\n", "/new/agent.jar"))
        .isEqualTo("netbeans_default_options=\"-J-Db=2 -J-javaagent:/new/agent.jar\"\n");
  }

  @Test
  void aBlankValueTakesTheOptionAlone() {
    String result = NetbeansConfEditor.withAgent("netbeans_default_options=\"  \"\n", "/a.jar");

    assertThat(result).isEqualTo("netbeans_default_options=\"-J-javaagent:/a.jar\"\n");
  }
}
