/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs a main class of the tests in a JVM of its own, for what a JVM decides once at startup (the
 * temporary directory, the modules it has). The JaCoCo agent of the build, if any, comes along, so
 * the code that runs there counts for the coverage too.
 */
final class ForkedJvm {

  /** How the JVM ended and what it printed, standard error included. */
  record Result(int exitCode, String output) {}

  private ForkedJvm() {}

  static Result run(List<String> jvmOptions, Class<?> mainClass, String... args)
      throws IOException, InterruptedException {
    List<String> command = new ArrayList<>();
    command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
    String coverage = System.getProperty("glassbox.forkedJvmArgs");
    if (coverage != null && !coverage.isBlank()) {
      command.add(coverage);
    }
    command.addAll(jvmOptions);
    command.add("-cp");
    command.add(System.getProperty("java.class.path"));
    command.add(mainClass.getName());
    command.addAll(List.of(args));
    Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
    String output = new String(process.getInputStream().readAllBytes(), UTF_8);
    return new Result(process.waitFor(), output);
  }
}
