/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package org.eclipse.jdt.ls.core.internal;

import java.util.List;

import org.eclipse.core.runtime.IProgressMonitor;

/**
 * The interface of the Java language server for commands of extension bundles, for compiling only:
 * the language server provides it at runtime. Same name and signature as in {@code
 * org.eclipse.jdt.ls.core}.
 */
public interface IDelegateCommandHandler {

  /**
   * Runs a command.
   *
   * @param commandId the command
   * @param arguments its arguments, as the client sent them
   * @param monitor the progress monitor
   * @return the result, sent to the client as JSON
   * @throws Exception on failure
   */
  Object executeCommand(String commandId, List<Object> arguments, IProgressMonitor monitor)
      throws Exception;
}
