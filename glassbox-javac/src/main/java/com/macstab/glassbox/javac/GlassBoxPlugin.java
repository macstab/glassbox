/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.lang.model.element.TypeElement;
import javax.tools.Diagnostic;

import com.macstab.glassbox.rules.OpenedElements;
import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.sun.source.util.JavacTask;
import com.sun.source.util.Plugin;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;
import com.sun.source.util.Trees;

/**
 * The GlassBox javac plugin, registered under the name {@code GlassBox}.
 *
 * <p>Arguments, separated by spaces:
 *
 * <ul>
 *   <li>{@code policy=<path or file URI>} points to a policy written by {@link PolicyJson}; without
 *       it the default policy applies,
 *   <li>{@code access=<path or file URI>}, repeatable, points to the elements opened for this
 *       compilation ({@link OpenedElements}); every access to them is checked. Missing files are
 *       skipped,
 *   <li>{@code scope=main} or {@code scope=test} tells which code is compiled; main code must not
 *       use the test API (GB0212),
 *   <li>{@code allowMain=true} downgrades GB0212 to a warning for {@code scope=main}; the opt-out
 *       applies to every use of the test API in main code, including {@code @GlassBoxFor},
 *   <li>{@code version=<percent-encoded project version>} is the version {@code until} is checked
 *       against (GB0502); only {@code %XX} escapes are decoded, a {@code +} stays a plus; without
 *       it nothing expires. The build passes it only when the policy requires {@code until}, so
 *       that a version change does not recompile a project that does not use it.
 * </ul>
 *
 * <p>Build plugins pass {@code file:} URIs so that paths with spaces survive javac's argument
 * splitting.
 *
 * <pre>
 * javac -processorpath glassbox-javac.jar:glassbox-rules.jar -Xplugin:"GlassBox policy=build/glassbox/policy.json" ...
 * </pre>
 */
public final class GlassBoxPlugin implements Plugin {

  /** The name used with {@code -Xplugin}. */
  public static final String NAME = "GlassBox";

  /** Creates the plugin; javac instantiates it through the service loader. */
  public GlassBoxPlugin() {}

  @Override
  public String getName() {
    return NAME;
  }

  @Override
  public void init(JavacTask task, String... args) {
    Arguments arguments = Arguments.parse(args);
    MainCodeChecker declarations = new MainCodeChecker(task, arguments.policy());
    AccessChecker accesses =
        arguments.opened().isEmpty()
            ? null
            : new AccessChecker(task, arguments.policy(), arguments.opened());
    TestCodeChecker testCode =
        new TestCodeChecker(
            task, arguments.policy(), arguments.opened(), arguments.scope() != Scope.MAIN);
    TestApiChecker testApi =
        arguments.scope() == Scope.MAIN
            ? new TestApiChecker(task, arguments.policy(), arguments.allowMain())
            : null;
    Trees trees = Trees.instance(task);
    List<String> pending = new ArrayList<>(arguments.warnings());
    task.addTaskListener(
        new TaskListener() {
          @Override
          public void finished(TaskEvent event) {
            if (!pending.isEmpty() && event.getCompilationUnit() != null) {
              // The plugin has no position when it starts; the first unit javac reports carries the
              // warning, which the compiler's own diagnostics then show like any other.
              for (String warning : pending) {
                trees.printMessage(
                    Diagnostic.Kind.WARNING,
                    warning,
                    event.getCompilationUnit(),
                    event.getCompilationUnit());
              }
              pending.clear();
            }
            TypeElement type = event.getTypeElement();
            if (event.getKind() == TaskEvent.Kind.ANALYZE
                && type != null
                && event.getCompilationUnit() != null) {
              declarations.check(event.getCompilationUnit(), type);
              testCode.check(event.getCompilationUnit(), type);
              if (testApi != null) {
                testApi.check(event.getCompilationUnit(), type);
              }
              if (accesses != null) {
                accesses.check(event.getCompilationUnit(), type);
              }
            }
          }
        });
  }

  static Policy readPolicy(String... args) {
    return Arguments.parse(args).policy();
  }

  /** Which code a compilation compiles; {@code UNKNOWN} without the {@code scope=} argument. */
  enum Scope {
    MAIN,
    TEST,
    UNKNOWN
  }

  /** The parsed plugin arguments. */
  record Arguments(
      Policy policy, OpenedElements opened, Scope scope, boolean allowMain, List<String> warnings) {

    static Arguments parse(String... args) {
      Policy policy = Policy.defaults();
      List<OpenedElements> opened = new ArrayList<>();
      Scope scope = Scope.UNKNOWN;
      boolean allowMain = false;
      String version = null;
      List<String> warnings = new ArrayList<>();
      for (String arg : args) {
        if (arg.startsWith("policy=")) {
          Path file = path(arg.substring("policy=".length()));
          policy = PolicyJson.read(read(file, "policy"), warnings::add);
        } else if (arg.startsWith("access=")) {
          // A missing file means that nothing was opened for this compilation.
          Path file = path(arg.substring("access=".length()));
          if (Files.isRegularFile(file)) {
            opened.add(OpenedElements.read(read(file, "list of opened elements")));
          }
        } else if (arg.startsWith("scope=")) {
          scope = Scope.valueOf(arg.substring("scope=".length()).toUpperCase(Locale.ROOT));
        } else if (arg.startsWith("allowMain=")) {
          allowMain = Boolean.parseBoolean(arg.substring("allowMain=".length()));
        } else if (arg.startsWith("version=")) {
          // Percent-encoded, like a file URI: javac splits the plugin arguments at blanks.
          version = percentDecode(arg.substring("version=".length()));
        } else if (!arg.isBlank()) {
          throw new IllegalArgumentException(
              "GlassBox: unknown plugin argument \""
                  + arg
                  + "\"; supported: policy=<path>, access=<path>, scope=main|test,"
                  + " allowMain=true|false, version=<project version>");
        }
      }
      if (version != null) {
        policy = policy.withProjectVersion(version);
      }
      return new Arguments(policy, OpenedElements.merge(opened), scope, allowMain, warnings);
    }

    /**
     * Decodes {@code %XX} escapes only. A {@code +} is a plus, as in a file URI, not a blank as in
     * form encoding: {@code 1.0.0+build.1} is a valid version. A {@code %} that does not start an
     * escape stays as written.
     */
    static String percentDecode(String value) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      for (int i = 0; i < value.length(); ) {
        char c = value.charAt(i);
        int high =
            c == '%' && i + 2 < value.length() ? Character.digit(value.charAt(i + 1), 16) : -1;
        int low = high < 0 ? -1 : Character.digit(value.charAt(i + 2), 16);
        if (low >= 0) {
          bytes.write(high * 16 + low);
          i += 3;
        } else {
          int next = value.offsetByCodePoints(i, 1);
          bytes.writeBytes(value.substring(i, next).getBytes(StandardCharsets.UTF_8));
          i = next;
        }
      }
      return bytes.toString(StandardCharsets.UTF_8);
    }

    private static Path path(String value) {
      return value.startsWith("file:") ? Path.of(URI.create(value)) : Path.of(value);
    }

    private static String read(Path file, String what) {
      try {
        return Files.readString(file, StandardCharsets.UTF_8);
      } catch (IOException e) {
        throw new UncheckedIOException("GlassBox: cannot read the " + what + " " + file, e);
      }
    }
  }
}
