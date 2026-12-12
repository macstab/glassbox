/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;

import com.macstab.glassbox.rules.Policy;
import com.macstab.glassbox.rules.PolicyFiles;
import com.macstab.glassbox.rules.PolicyJson;

/**
 * Writes the GlassBox policy before compilation. The GlassBox javac plugin, which the build
 * extension adds to the compiler plugin, reads it while compiling main and test code.
 */
@Mojo(name = "policy", defaultPhase = LifecyclePhase.INITIALIZE, threadSafe = true)
public class PolicyMojo extends AbstractGlassBoxMojo {

  /** Creates the mojo; Maven instantiates it. */
  public PolicyMojo() {}

  @Override
  public void execute() throws MojoExecutionException {
    if (skip) {
      getLog().info("GlassBox: skipped (glassbox.skip)");
      return;
    }
    Path file = policyFile().toPath();
    try {
      Files.createDirectories(file.getParent());
      Policy policy = policy();
      Files.writeString(file, PolicyJson.write(policy), StandardCharsets.UTF_8);
      // Beside the policy, not in it: the policy is an input of the compilations.
      Files.writeString(
          file.resolveSibling(PolicyFiles.VERSION_FILE),
          policy.projectVersion() + "\n",
          StandardCharsets.UTF_8);
      // Opened elements of an earlier build must not reach this build's compilations.
      for (String name : List.of("opened-main.json", "opened-test.json")) {
        Files.deleteIfExists(accessDirectory().toPath().resolve(name));
      }
    } catch (IOException e) {
      throw new MojoExecutionException("GlassBox: cannot write the policy " + file, e);
    }
  }
}
