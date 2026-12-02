/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse.p2;

import org.eclipse.core.runtime.adaptor.EclipseStarter;

/**
 * Runs one Equinox application of the build (the p2 publisher, the p2 director) and ends the JVM
 * when it returns: started without the Eclipse launcher, the framework would keep running.
 */
public final class P2Launcher {

  private P2Launcher() {}

  /**
   * Runs the application named in config.ini.
   *
   * @param args the arguments of the Eclipse launcher and the application
   * @throws Exception if the framework cannot start
   */
  public static void main(String[] args) throws Exception {
    Object result = EclipseStarter.run(args, null);
    EclipseStarter.shutdown();
    // No result: the application failed to start or threw; Equinox has logged why.
    System.exit(result == null ? 13 : result instanceof Integer code ? code : 0);
  }
}
