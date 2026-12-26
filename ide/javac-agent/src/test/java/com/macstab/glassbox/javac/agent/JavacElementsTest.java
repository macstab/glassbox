/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.lang.model.element.AnnotationMirror;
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

  // ---- where a type comes from, to tell its module

  /** Shaped like javac's {@code ClassSymbol}: the files are fields. */
  private record Symbol(Object sourcefile, Object classfile) {}

  /** A file object with any URI, also one without a path, as javac's jar entries have. */
  private static JavaFileObject file(String text) {
    return new SimpleJavaFileObject(URI.create("string:///file"), JavaFileObject.Kind.OTHER) {
      @Override
      public URI toUri() {
        return URI.create(text);
      }
    };
  }

  @Test
  void aTypeComesFromItsSourceFileElseFromItsClassFileOrItsJar() {
    // Absolute in the form of the platform: on Windows a file URI carries the drive.
    Path source = Path.of("/work/checkout/src/main/java/com/acme/Calc.java").toAbsolutePath();
    Path classes =
        Path.of("/work/checkout/build/classes/java/main/com/acme/Calc.class").toAbsolutePath();
    Path jar = Path.of("/work/lib/calc.jar").toAbsolutePath();
    // javac names the source of a class file by its name only.
    JavaFileObject named = file("Calc.java");

    assertThat(JavacElements.location(new Symbol(file(source.toUri().toString()), null)))
        .isEqualTo(source);
    assertThat(JavacElements.location(new Symbol(named, file(classes.toUri().toString()))))
        .isEqualTo(classes);
    assertThat(
            JavacElements.location(
                new Symbol(null, file("jar:" + jar.toUri() + "!/com/acme/Calc.class"))))
        .isEqualTo(jar);
  }

  @Test
  void aTypeFromNoFileOnTheDiskComesFromNowhere() {
    assertThat(JavacElements.location(new Symbol(null, null))).isNull();
    assertThat(JavacElements.location(new Symbol("Calc.java", "Calc.class"))).isNull();
    assertThat(JavacElements.location(new Symbol(null, file("jrt:/java.base/java/lang/A.class"))))
        .isNull();
    assertThat(JavacElements.location(new Symbol(null, file("jar:http://host/lib.jar!/A.class"))))
        .isNull();
    assertThat(JavacElements.location(new Symbol(null, file("jar:file:/work/lib.jar")))).isNull();
  }

  // ---- the class a member of an annotation holds

  @Test
  void theClassAMemberOfAnAnnotationHoldsIsItsElementElseNone() throws Exception {
    TypeElement first =
        analyze(
            "com.acme.WithString",
            """
            package com.acme;
            @interface Mark { Class<?> type() default void.class; String name() default ""; }
            @Mark(type = String.class) class WithString {}
            @Mark(type = void.class) class WithVoid {}
            @Mark(name = "x") class WithoutType {}
            """);
    Map<String, AnnotationMirror> marks = new HashMap<>();
    for (TypeElement type :
        ElementFilter.typesIn(first.getEnclosingElement().getEnclosedElements())) {
      if (!type.getAnnotationMirrors().isEmpty()) {
        marks.put(type.getSimpleName().toString(), type.getAnnotationMirrors().get(0));
      }
    }

    assertThat(JavacElements.typeElement(marks.get("WithString"), "type"))
        .extracting(type -> type.getQualifiedName().toString())
        .isEqualTo("java.lang.String");
    assertThat(JavacElements.typeElement(marks.get("WithVoid"), "type")).isNull();
    assertThat(JavacElements.typeElement(marks.get("WithoutType"), "type")).isNull();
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
