/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GlassBoxCompletionsTest {

  @TempDir Path dir;

  @Test
  void offersTheMembersOfTheMainCodeThatAreNotOpenedYet() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                public class Calc {
                  @GlassBox private int opened;
                  private int state;
                  private static int counter;
                  public int visible;
                  private int twice(int value, String label) { return 2 * value; }
                }
                """)
            .test(
                "com/acme/other/CalcTest.java",
                """
                package com.acme.other;
                class CalcTest {
                  int use(com.acme.Calc calc) { return calc.st; }
                  int count() { return com.acme.Calc.co; }
                }
                """)
            .parse();
    String test = "test/com/acme/other/CalcTest.java";

    List<GlassBoxCompletions.Item> members = items(workspace, test, "calc.st");
    List<GlassBoxCompletions.Item> statics = items(workspace, test, "Calc.co");

    assertThat(members)
        .containsExactlyInAnyOrder(
            new GlassBoxCompletions.Item("state", false, "", "int", "@GlassBox"),
            new GlassBoxCompletions.Item("counter", false, "", "int", "@GlassBox"),
            new GlassBoxCompletions.Item("twice", true, "(int, String)", "int", "@GlassBox"));
    assertThat(statics).extracting(GlassBoxCompletions.Item::name).containsExactly("counter");
  }

  @Test
  void offersTheMembersThatAGlassBoxOnTheirClassDoesNotSelect() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @GlassBox(value = "fields only", fields = true, methods = false)
                public class Calc {
                  private int state;
                  private int twice(int value) { return 2 * value; }
                }
                """)
            .test(
                "com/acme/other/CalcTest.java",
                """
                package com.acme.other;
                class CalcTest {
                  int use(com.acme.Calc calc) { return calc.tw; }
                }
                """)
            .parse();

    // The class's @GlassBox opens its fields, not twice(): the agent does not offer twice(), the
    // fix opens it with @GlassBox on the method, so completion must offer it.
    assertThat(items(workspace, "test/com/acme/other/CalcTest.java", "calc.tw"))
        .extracting(GlassBoxCompletions.Item::name)
        .containsExactly("twice");
  }

  @Test
  void offersNoMemberOfAClassWhoseGlassBoxOpensAll() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                import com.macstab.glassbox.GlassBox;
                @SuppressWarnings("unused")
                @GlassBox(all = true)
                public class Calc {
                  private int state;
                  private int twice(int value) { return 2 * value; }
                }
                """)
            .test(
                "com/acme/other/CalcTest.java",
                """
                package com.acme.other;
                class CalcTest {
                  int use(com.acme.Calc calc) { return calc.tw; }
                }
                """)
            .parse();

    assertThat(items(workspace, "test/com/acme/other/CalcTest.java", "calc.tw")).isEmpty();
  }

  @Test
  void offersLibraryMembersUntilTheTestClassDeclaresThem() {
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "com/acme/sdk/Client.java",
                    """
                    package com.acme.sdk;
                    public class Client {
                      private int retries;
                      private void reset() {}
                    }
                    """))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                import com.acme.sdk.Client;
                import com.macstab.glassbox.api.GlassBoxFor;
                class ClientTest {
                  @GlassBoxFor(methods = "reset") Client client = new Client();
                  Object use() { return client.re; }
                }
                """)
            .parse();

    assertThat(items(workspace, "test/com/acme/ClientTest.java", "client.re"))
        .containsExactly(new GlassBoxCompletions.Item("retries", false, "", "int", "@GlassBoxFor"));
  }

  @Test
  void aHiddenSuperclassPrivateMemberIsNotOfferedWhenASubclassFieldOfTheSameNameIsVisible() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Parent.java",
                """
                package com.acme;
                public class Parent {
                  private int count;
                }
                """)
            .main(
                "com/acme/Child.java",
                """
                package com.acme;
                public class Child extends Parent {
                  public int count;
                }
                """)
            .test(
                "com/acme/other/ChildTest.java",
                """
                package com.acme.other;
                class ChildTest {
                  int use(com.acme.Child value) { return value.co; }
                }
                """)
            .parse();

    // Child.count already is accessible; offering Parent's hidden, private count would annotate
    // the wrong field, which value.count never reaches.
    assertThat(items(workspace, "test/com/acme/other/ChildTest.java", "value.co")).isEmpty();
  }

  @Test
  void offersNothingInATestOfTheSameClass() {
    Workspace workspace =
        new Workspace(dir)
            .main(
                "com/acme/Calc.java",
                """
                package com.acme;
                public class Calc {
                  int packageVisible;
                }
                """)
            .test(
                "com/acme/CalcTest.java",
                """
                package com.acme;
                class CalcTest {
                  int use(Calc calc) { return calc.pa; }
                }
                """)
            .parse();

    assertThat(items(workspace, "test/com/acme/CalcTest.java", "calc.pa")).isEmpty();
  }

  private static List<GlassBoxCompletions.Item> items(
      Workspace workspace, String path, String marker) {
    // offset() points just inside the marker.
    int dot = workspace.offset(path, marker) - 1 + marker.indexOf('.');
    return GlassBoxCompletions.notOpened(workspace.unit(path), dot, workspace);
  }
}
