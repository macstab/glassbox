/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.rules;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Which source files are test code: the one rule every part of GlassBox applies, the compiler
 * agents in the IDEs as well as the build.
 *
 * <ul>
 *   <li>The build names its test source directories ({@link Policy#testSourceRoots()}, written to
 *       {@code policy.json} by the Gradle and Maven plugins): a file below one of them is test
 *       code, every other file is not.
 *   <li>Without them (no build ran yet), the Gradle and Maven layout decides: a file in {@code
 *       src/<set>/(java|kotlin|groovy|scala)/} is test code unless {@code <set>} is {@code main}.
 * </ul>
 */
public final class TestSources {

  private static final Pattern SOURCE_SET =
      Pattern.compile("(?:^|/)src/([^/]+)/(?:java|kotlin|groovy|scala)/");

  private TestSources() {}

  /**
   * Tells whether a source file is test code.
   *
   * @param file the path of the source file
   * @param testSourceRoots the build's test source directories, empty if unknown
   * @return {@code true} for test code
   */
  public static boolean isTest(String file, List<String> testSourceRoots) {
    String path = normalize(file);
    if (!testSourceRoots.isEmpty()) {
      for (String root : testSourceRoots) {
        String directory = root.endsWith("/") ? root : root + "/";
        if (path.regionMatches(ignoreCase(path), 0, directory, 0, directory.length())) {
          return true;
        }
      }
      return false;
    }
    String set = null;
    Matcher matcher = SOURCE_SET.matcher(path);
    while (matcher.find()) {
      set = matcher.group(1);
    }
    return set != null && !set.equals("main");
  }

  /** The path with {@code /} as separator, as policies store it. */
  static String normalize(String path) {
    return path.replace('\\', '/');
  }

  /** Windows paths ({@code C:/...}) compare without case. */
  private static boolean ignoreCase(String path) {
    return path.length() > 1 && path.charAt(1) == ':' && Character.isLetter(path.charAt(0));
  }
}
