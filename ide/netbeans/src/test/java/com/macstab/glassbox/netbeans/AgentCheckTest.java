/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.netbeans;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AgentCheckTest {

  @TempDir Path dir;

  @Test
  void prefersTheInstallationConfWhenItIsWritable() throws IOException {
    Path install = Files.createDirectories(dir.resolve("install/etc"));
    Files.writeString(install.resolve("netbeans.conf"), "netbeans_default_options=\"\"");
    Path userDir = Files.createDirectories(dir.resolve("user/etc"));
    Files.writeString(userDir.resolve("netbeans.conf"), "netbeans_default_options=\"\"");
    System.setProperty("netbeans.home", dir.resolve("install/bin").toString());
    System.setProperty("netbeans.user", dir.resolve("user").toString());

    try {
      assertThat(AgentCheck.writableConfFile())
          .isEqualTo(install.resolve("netbeans.conf").toFile());
    } finally {
      System.clearProperty("netbeans.home");
      System.clearProperty("netbeans.user");
    }
  }

  @Test
  void fallsBackToTheUserConfWhenTheInstallationHasNone() throws IOException {
    Path userDir = Files.createDirectories(dir.resolve("user/etc"));
    Files.writeString(userDir.resolve("netbeans.conf"), "netbeans_default_options=\"\"");
    System.setProperty("netbeans.home", dir.resolve("no-such-install/bin").toString());
    System.setProperty("netbeans.user", dir.resolve("user").toString());

    try {
      assertThat(AgentCheck.writableConfFile())
          .isEqualTo(userDir.resolve("netbeans.conf").toFile());
    } finally {
      System.clearProperty("netbeans.home");
      System.clearProperty("netbeans.user");
    }
  }

  @Test
  void isNullWhenNeitherFileExists() {
    System.setProperty("netbeans.home", dir.resolve("no-such-install/bin").toString());
    System.setProperty("netbeans.user", dir.resolve("no-such-user").toString());

    try {
      assertThat(AgentCheck.writableConfFile()).isNull();
    } finally {
      System.clearProperty("netbeans.home");
      System.clearProperty("netbeans.user");
    }
  }
}
