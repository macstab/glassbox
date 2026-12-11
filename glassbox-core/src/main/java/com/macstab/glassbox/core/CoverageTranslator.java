/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.macstab.glassbox.core.internal.ClassId;
import com.macstab.glassbox.core.internal.ExecutionData;

/**
 * Makes the JaCoCo coverage of tests that ran on the opened classes valid for the original classes.
 *
 * <p>JaCoCo identifies a class by a checksum of its bytes, so the agent records the tests against
 * the ids of the opened classes, and every report built from the compiler output would match none
 * of them. Opening changes only access flags (and drops {@code PermittedSubclasses}), never code,
 * so JaCoCo places exactly the same probes into an opened class as into its original. Replacing
 * each opened id by the original id therefore yields exactly the data the tests would have recorded
 * on the original classes: every report, aggregation and tool then reads the compiler output
 * together with the translated data.
 *
 * <p>Translation is idempotent: data that holds no opened id is left untouched, byte for byte.
 */
public final class CoverageTranslator {

  /** A command-line argument: quoted as a whole (as JaCoCo quotes paths with spaces) or not. */
  private static final Pattern ARGUMENT = Pattern.compile("\"([^\"]*)\"|(\\S+)");

  private static final String AGENT = "-javaagent:";

  private CoverageTranslator() {}

  /**
   * Maps the id of every opened class to the id of its original: for each class file below an
   * opened directory whose original, found by its relative path below an original directory, has
   * different bytes.
   *
   * @param originalDirs the original classes, for example the compiler output and the original
   *     library classes; missing directories are skipped
   * @param openedDirs the opened classes; missing directories are skipped
   * @return opened id to original id
   */
  public static Map<Long, Long> classIds(List<Path> originalDirs, List<Path> openedDirs) {
    Map<String, Path> originals = new HashMap<>();
    for (Path dir : originalDirs) {
      originals.putAll(classFiles(dir));
    }
    Map<Long, Long> ids = new LinkedHashMap<>();
    for (Path dir : openedDirs) {
      for (Map.Entry<String, Path> file : classFiles(dir).entrySet()) {
        Path original = originals.get(file.getKey());
        if (original != null) {
          byte[] openedBytes = read(file.getValue());
          byte[] originalBytes = read(original);
          if (!Arrays.equals(openedBytes, originalBytes)) {
            ids.putIfAbsent(ClassId.of(openedBytes), ClassId.of(originalBytes));
          }
        }
      }
    }
    return ids;
  }

  /**
   * Replaces the opened class ids in a JaCoCo execution data file ({@code *.exec}) by the original
   * ids. Every dump (header, session and classes) stays in place; within one dump, a class recorded
   * under both ids is merged. The file is replaced only if something changes.
   *
   * @param executionData the file; a missing file has nothing to translate
   * @param classIds opened id to original id, from {@link #classIds}
   * @return the number of class entries whose id was replaced
   * @throws UncheckedIOException if the file cannot be read or written, is not execution data of
   *     format {@code 0x1007} (JaCoCo 0.7.5 and later), or holds a class under both ids with
   *     different probes; the file is then left as it is
   */
  public static int translate(Path executionData, Map<Long, Long> classIds) {
    if (classIds.isEmpty() || !Files.isRegularFile(executionData)) {
      return 0;
    }
    try {
      List<ExecutionData.Block> blocks;
      try (InputStream in = Files.newInputStream(executionData)) {
        blocks = ExecutionData.read(in);
      }
      int translated = 0;
      for (ExecutionData.Block block : blocks) {
        if (block instanceof ExecutionData.ClassData data && classIds.containsKey(data.id())) {
          translated++;
        }
      }
      List<ExecutionData.Block> result = ExecutionData.translate(blocks, classIds);
      if (!result.equals(blocks)) {
        // Written next to the file and moved over it, so a reader never sees half a file.
        Path temporary =
            Files.createTempFile(
                executionData.toAbsolutePath().getParent(),
                executionData.getFileName().toString(),
                ".glassbox");
        try {
          try (OutputStream out = Files.newOutputStream(temporary)) {
            ExecutionData.write(result, out);
          }
          Files.move(temporary, executionData, StandardCopyOption.REPLACE_EXISTING);
        } finally {
          Files.deleteIfExists(temporary);
        }
      }
      return translated;
    } catch (IOException e) {
      throw new UncheckedIOException(
          "Cannot translate the JaCoCo execution data "
              + executionData
              + " to the original classes: "
              + e.getMessage(),
          e);
    }
  }

  /**
   * The execution data files of the JaCoCo agents in JVM command lines: the {@code destfile} of
   * every {@code -javaagent:} whose jar name contains {@code jacoco} and whose {@code output} is
   * {@code file} (the default), {@code jacoco.exec} if it has none. An argument may be quoted as a
   * whole, as JaCoCo's build plugins quote paths with spaces.
   *
   * @param basedir the directory a relative {@code destfile} is resolved against
   * @param commandLines JVM arguments, for example {@code argLine}
   * @return the files, absolute and in order of appearance
   */
  public static Set<Path> destinationFiles(Path basedir, List<String> commandLines) {
    Set<Path> files = new LinkedHashSet<>();
    for (String commandLine : commandLines) {
      if (!commandLine.contains(AGENT)) {
        continue;
      }
      Matcher matcher = ARGUMENT.matcher(commandLine);
      while (matcher.find()) {
        String argument = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
        if (!argument.startsWith(AGENT)) {
          continue;
        }
        String agent = argument.substring(AGENT.length());
        int equals = agent.indexOf('=');
        String jar = equals < 0 ? agent : agent.substring(0, equals);
        String jarName = jar.substring(Math.max(jar.lastIndexOf('/'), jar.lastIndexOf('\\')) + 1);
        if (!jarName.toLowerCase(Locale.ROOT).contains("jacoco")) {
          continue;
        }
        String destfile = "jacoco.exec";
        String output = "file";
        for (String option : equals < 0 ? new String[0] : agent.substring(equals + 1).split(",")) {
          if (option.startsWith("destfile=")) {
            destfile = option.substring("destfile=".length());
          } else if (option.startsWith("output=")) {
            output = option.substring("output=".length());
          }
        }
        if (output.equals("file")) {
          files.add(basedir.resolve(destfile).toAbsolutePath().normalize());
        }
      }
    }
    return files;
  }

  private static Map<String, Path> classFiles(Path dir) {
    Map<String, Path> result = new HashMap<>();
    if (!Files.isDirectory(dir)) {
      return result;
    }
    try (Stream<Path> files = Files.walk(dir)) {
      files
          .filter(file -> file.toString().endsWith(".class") && Files.isRegularFile(file))
          .forEach(file -> result.put(dir.relativize(file).toString().replace('\\', '/'), file));
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + dir, e);
    }
    return result;
  }

  private static byte[] read(Path file) {
    try {
      return Files.readAllBytes(file);
    } catch (IOException e) {
      throw new UncheckedIOException("Cannot read " + file, e);
    }
  }
}
