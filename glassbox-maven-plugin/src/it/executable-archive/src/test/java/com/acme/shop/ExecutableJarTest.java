package com.acme.shop;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;

/** Writes the executable jar glassbox:verify is asked to check; see the plugin's configuration. */
class ExecutableJarTest {

  @Test
  void writesAJarWithALaunchScript() throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    out.write("#!/bin/sh\nexec java -jar \"$0\" \"$@\"\n".getBytes(StandardCharsets.UTF_8));
    try (ZipOutputStream zip = new ZipOutputStream(out)) {
      zip.putNextEntry(new ZipEntry("hello.txt"));
      zip.write("hello".getBytes(StandardCharsets.UTF_8));
      zip.closeEntry();
    }
    Path target = Path.of("target");
    Files.createDirectories(target);
    Files.write(target.resolve("executable.jar"), out.toByteArray());
  }
}
