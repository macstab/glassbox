/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.javac;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.lang.model.element.TypeElement;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyJson;
import com.sun.source.util.JavacTask;
import com.sun.source.util.Plugin;
import com.sun.source.util.TaskEvent;
import com.sun.source.util.TaskListener;

/**
 * The GlassBox javac plugin, registered under the name {@code GlassBox}.
 *
 * <p>Arguments, separated by spaces: {@code policy=<path>} points to a policy written by {@link
 * PolicyJson}; without it the default policy applies.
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
    Policy policy = readPolicy(args);
    MainCodeChecker checker = new MainCodeChecker(task, policy);
    task.addTaskListener(
        new TaskListener() {
          @Override
          public void finished(TaskEvent event) {
            TypeElement type = event.getTypeElement();
            if (event.getKind() == TaskEvent.Kind.ANALYZE
                && type != null
                && event.getCompilationUnit() != null) {
              checker.check(event.getCompilationUnit(), type);
            }
          }
        });
  }

  static Policy readPolicy(String... args) {
    Policy policy = Policy.defaults();
    for (String arg : args) {
      if (arg.startsWith("policy=")) {
        Path file = Path.of(arg.substring("policy=".length()));
        try {
          policy = PolicyJson.read(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException e) {
          throw new UncheckedIOException("GlassBox: cannot read the policy " + file, e);
        }
      } else if (!arg.isBlank()) {
        throw new IllegalArgumentException(
            "GlassBox: unknown plugin argument \"" + arg + "\"; supported: policy=<path>");
      }
    }
    return policy;
  }
}
