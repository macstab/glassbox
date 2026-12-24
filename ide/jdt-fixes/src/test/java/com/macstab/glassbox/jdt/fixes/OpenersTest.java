/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.jdt.fixes;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.core.dom.ASTVisitor;
import org.eclipse.jdt.core.dom.ClassInstanceCreation;
import org.eclipse.jdt.core.dom.CompilationUnit;
import org.eclipse.jdt.core.dom.MethodInvocation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.macstab.glassbox.rules.GlassBoxForSource;
import com.macstab.glassbox.rules.Policy;

/** Declaring {@code @GlassBoxFor} for a library member at a place, as the entry points offer it. */
class OpenersTest {

  private static final String TEST = "test/com/acme/ClientTest.java";

  @TempDir Path dir;

  @Test
  void declaresTheMemberOnTheTestClassWhenNoReceiverIsNamed() {
    Workspace workspace = workspace();
    MethodInvocation call = reset(workspace);
    Session session = new Session(workspace.unit(TEST), workspace.source(TEST));

    boolean changed =
        Openers.openWithGlassBoxFor(session, call, call.resolveMethodBinding(), Policy.defaults());

    assertThat(changed).isTrue();
    assertThat(session.apply())
        .contains(
            "@GlassBoxFor(type = Client.class, methods = \"reset\", reason = \"\")\nclass ClientTest");
  }

  @Test
  void aTypeLevelDeclarationUsesTheLineDelimiterOfTheDocument() {
    Workspace workspace =
        new Workspace(dir)
            .library(library())
            .test(
                "com/acme/ClientTest.java",
                "package com.acme;\r\nimport com.acme.sdk.Client;\r\nclass ClientTest {\r\n"
                    + "  Client client = new Client();\r\n  void use() { client.reset(); }\r\n}\r\n")
            .parse();
    MethodInvocation call = reset(workspace);
    Session session = new Session(workspace.unit(TEST), workspace.source(TEST));

    Openers.openWithGlassBoxFor(session, call, call.resolveMethodBinding(), Policy.defaults());

    String result = session.apply();
    assertThat(result)
        .contains("reason = \"\")\r\nclass ClientTest")
        .doesNotContainPattern("(?<!\\r)\\n");
  }

  @Test
  void declaresTheMemberOnTheNamedReceiver() {
    Workspace workspace = workspace();
    MethodInvocation call = reset(workspace);
    Session session = new Session(workspace.unit(TEST), workspace.source(TEST));

    boolean changed =
        Openers.openWithGlassBoxFor(
            session, call, call.resolveMethodBinding(), call.getExpression(), Policy.defaults());

    assertThat(changed).isTrue();
    assertThat(session.apply())
        .contains("@GlassBoxFor(methods = \"reset\", reason = \"\") Client client");
  }

  @Test
  void aMemberDeclaredAlreadyChangesNothing() {
    Workspace workspace = workspace();
    MethodInvocation call = reset(workspace);
    Session first = new Session(workspace.unit(TEST), workspace.source(TEST));
    Openers.openWithGlassBoxFor(first, call, call.resolveMethodBinding(), Policy.defaults());
    String declared = first.apply();

    Workspace again =
        new Workspace(dir.resolve("again"))
            .library(library())
            .test("com/acme/ClientTest.java", declared)
            .parse();
    MethodInvocation secondCall = reset(again);
    Session second = new Session(again.unit(TEST), again.source(TEST));

    assertThat(
            Openers.openWithGlassBoxFor(
                second, secondCall, secondCall.resolveMethodBinding(), Policy.defaults()))
        .isFalse();
    assertThat(second.apply()).isEqualTo(declared);
  }

  @Test
  void aConstructorPatternNamesTheSourceParametersOfAnInnerClassAndAVarargsParameterAsArray() {
    // The contract: no synthetic enclosing instance, a varargs parameter written as an array; the
    // binary types of a library and the source types of another project alike.
    String nested =
        """
        package com.acme.%s;
        public class Outer {
          public class Inner { private Inner(String name) {} }
        }
        """;
    String varargs =
        """
        package com.acme.%s;
        public class Many { private Many(String... names) {} }
        """;
    Workspace workspace =
        new Workspace(dir)
            .library(
                Map.of(
                    "com/acme/sdk/Outer.java", nested.formatted("sdk"),
                    "com/acme/sdk/Many.java", varargs.formatted("sdk")))
            .main("com/acme/own/Outer.java", nested.formatted("own"))
            .main("com/acme/own/Many.java", varargs.formatted("own"))
            .test(
                "com/acme/ClientTest.java",
                """
                package com.acme;
                class ClientTest {
                  Object[] use(com.acme.sdk.Outer binary, com.acme.own.Outer source) {
                    return new Object[] {
                      binary.new Inner("x"), new com.acme.sdk.Many("a", "b"),
                      source.new Inner("x"), new com.acme.own.Many("a", "b")
                    };
                  }
                }
                """)
            .parse();
    List<String> patterns = new ArrayList<>();
    workspace
        .unit(TEST)
        .accept(
            new ASTVisitor() {
              @Override
              public boolean visit(ClassInstanceCreation node) {
                patterns.add(Openers.patternFor(node.resolveConstructorBinding()));
                return true;
              }
            });

    String inner = GlassBoxForSource.constructor(List.of("java.lang.String"));
    String many = GlassBoxForSource.constructor(List.of("java.lang.String[]"));
    assertThat(inner).isEqualTo("\\(java\\.lang\\.String\\)");
    assertThat(many).isEqualTo("\\(java\\.lang\\.String\\[\\]\\)");
    assertThat(patterns).containsExactly(inner, many, inner, many);
  }

  private Workspace workspace() {
    return new Workspace(dir)
        .library(library())
        .test(
            "com/acme/ClientTest.java",
            """
            package com.acme;
            import com.acme.sdk.Client;
            class ClientTest {
              Client client = new Client();
              void use() { client.reset(); }
            }
            """)
        .parse();
  }

  private static Map<String, String> library() {
    return Map.of(
        "com/acme/sdk/Client.java",
        """
        package com.acme.sdk;
        public class Client {
          private void reset() {}
        }
        """);
  }

  private static MethodInvocation reset(Workspace workspace) {
    CompilationUnit unit = workspace.unit(TEST);
    MethodInvocation[] found = new MethodInvocation[1];
    unit.accept(
        new ASTVisitor() {
          @Override
          public boolean visit(MethodInvocation node) {
            if (node.getName().getIdentifier().equals("reset")) {
              found[0] = node;
            }
            return true;
          }
        });
    return found[0];
  }
}
