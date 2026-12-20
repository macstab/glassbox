/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;

import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.util.ElementFilter;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;

import org.junit.jupiter.api.Test;

import com.sun.source.util.JavacTask;

/**
 * The parameter list a constructor pattern of {@code @GlassBoxFor} is matched against: the erasure
 * the build reads from the descriptor.
 */
class JavacElementsTest {

  @Test
  void theParametersAreTheErasuresAsTheBuildReadsThem() throws Exception {
    TypeElement box =
        analyze(
            "com.acme.Box",
            """
            package com.acme;
            public class Box<T, N extends Number & Comparable<N>> {
              Box(T value, N[] numbers, java.util.List<T> all, int size) {}
              Box(N bounded, Missing unresolved) {}
            }
            """);
    List<ExecutableElement> constructors = ElementFilter.constructorsIn(box.getEnclosedElements());

    // A type variable is its first bound, also when the bound is an intersection; a type the
    // compiler cannot resolve keeps the name it is written with.
    assertThat(constructors)
        .extracting(JavacElements::parameters)
        .containsExactly(
            "java.lang.Object, java.lang.Number[], java.util.List, int",
            "java.lang.Number, Missing");
  }

  private static TypeElement analyze(String name, String source) throws Exception {
    JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
    JavaFileObject file =
        new SimpleJavaFileObject(
            URI.create("string:///" + name.replace('.', '/') + ".java"),
            JavaFileObject.Kind.SOURCE) {
          @Override
          public CharSequence getCharContent(boolean ignoreEncodingErrors) {
            return source;
          }
        };
    JavacTask task =
        (JavacTask)
            compiler.getTask(
                null, null, diagnostic -> {}, List.of("-proc:none"), null, List.of(file));
    task.analyze();
    return task.getElements().getTypeElement(name);
  }
}
