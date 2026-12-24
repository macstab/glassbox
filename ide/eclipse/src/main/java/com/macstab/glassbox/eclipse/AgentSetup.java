/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.eclipse;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

import org.eclipse.core.runtime.FileLocator;
import org.eclipse.core.runtime.IStatus;
import org.eclipse.core.runtime.Platform;
import org.eclipse.core.runtime.Status;
import org.eclipse.core.runtime.URIUtil;
import org.eclipse.core.runtime.preferences.IEclipsePreferences;
import org.eclipse.core.runtime.preferences.InstanceScope;
import org.eclipse.jface.dialogs.MessageDialog;
import org.eclipse.swt.widgets.Display;
import org.eclipse.ui.IStartup;
import org.eclipse.ui.PlatformUI;
import org.eclipse.ui.statushandlers.StatusManager;
import org.jspecify.annotations.Nullable;
import org.osgi.framework.Bundle;
import org.osgi.service.prefs.BackingStoreException;

import com.macstab.glassbox.rules.AgentJars;

/**
 * Checks at startup that the GlassBox agent runs in this Eclipse, and that it is the one of the
 * installed plugin; without it the compiler reports opened members as not visible. If it is
 * missing, offers to add it to {@code eclipse.ini} and to restart; if an older one runs (the plugin
 * was updated, the agent is still the one of the old version), offers to update it the same way. If
 * the ini file is missing or read-only, a one-time notification names the manual {@code
 * -javaagent:} line.
 */
public final class AgentSetup implements IStartup {

  private static final String AGENT = "lib/glassbox-jdt-agent.jar";
  private static final String PLUGIN = "com.macstab.glassbox.eclipse";
  private static final String DECLINED = "agentDeclined";
  private static final String MANUAL_NOTICE_FOR = "manualNoticeFor";

  private static final String ADD = "Add and Restart";
  private static final String UPDATE = "Update and Restart";
  private static final String NOT_NOW = "Not Now";
  private static final String NEVER = "Don't Ask Again";

  /** Creates the startup hook; Eclipse instantiates it. */
  public AgentSetup() {}

  @Override
  public void earlyStartup() {
    Path bundled = bundledAgent();
    if (bundled == null) {
      return;
    }
    setUp(bundled, launcher(), AgentSetup::askInWorkbench);
  }

  /** Asks whether to add the agent to an ini file, or to update it there. */
  @FunctionalInterface
  interface Question {
    /**
     * Asks, without blocking the caller.
     *
     * @param ini the writable ini file the launcher reads
     * @param agent the stable copy of the agent to name there
     * @param update whether an older agent runs, rather than none
     */
    void ask(Path ini, Path agent, boolean update);
  }

  /**
   * What the startup does once the plugin's agent jar is located: nothing if the right agent runs
   * or the user declined; else the question, or the manual notice if the ini file cannot be
   * written.
   */
  static void setUp(Path bundled, @Nullable Path launcher, Question question) {
    Path ini = launcher == null ? null : writableIni(launcher);
    AgentJars.Action action =
        AgentJars.decide(runningAgent(), AgentJars.version(bundled), declined());
    if (ini == null && !noticeDue(action)) {
      return;
    }
    Path agent = action == AgentJars.Action.NONE ? null : stableAgent(bundled);
    if (agent == null) {
      return;
    }
    if (ini == null) {
      noticeManualSetup(launcher, agent, action, AgentJars.version(bundled));
      return;
    }
    if (alreadyConfigured(ini, agent)) {
      return;
    }
    question.ask(ini, agent, action == AgentJars.Action.UPDATE);
  }

  private static void askInWorkbench(Path ini, Path agent, boolean update) {
    PlatformUI.getWorkbench()
        .getDisplay()
        .asyncExec(() -> {
          int choice =
              new MessageDialog(
                      Display.getCurrent().getActiveShell(),
                      "GlassBox",
                      null,
                      question(ini, update),
                      MessageDialog.QUESTION,
                      0,
                      buttons(update))
                  .open();
          answer(choice, ini, agent, () -> PlatformUI.getWorkbench().restart());
        });
  }

  /** The question that offers to add the agent to {@code ini}, or to update it there. */
  static String question(Path ini, boolean update) {
    return update
        ? "The GlassBox agent that runs in this Eclipse is older than the one of the"
            + " installed plugin.\n\nUpdate it in "
            + ini
            + " and restart Eclipse?"
        : "The GlassBox agent is not active, so the compiler reports members opened"
            + " by @GlassBox and @GlassBoxFor as not visible in tests.\n\nAdd it to "
            + ini
            + " and restart Eclipse?";
  }

  /** The answers to the question, the first the one that installs the agent. */
  static String[] buttons(boolean update) {
    return update ? new String[] {UPDATE, NOT_NOW} : new String[] {ADD, NOT_NOW, NEVER};
  }

  /**
   * Acts on the answer: installs the agent and restarts, or remembers not to ask again.
   *
   * @param choice the index of the button chosen in {@link #buttons}
   * @param ini the ini file to add the agent to
   * @param agent the agent to add
   * @param restart restarts Eclipse
   */
  static void answer(int choice, Path ini, Path agent, Runnable restart) {
    if (choice == 0 && install(ini, agent)) {
      restart.run();
    } else if (choice == 2) {
      decline();
    }
  }

  /** The agent publishes its version in a system property; agents of 1.x published "true". */
  static @Nullable String runningAgent() {
    Object marker = System.getProperties().get("com.macstab.glassbox.jdt.hooks");
    return marker == null ? null : marker.toString();
  }

  /** Whether the agent runs. */
  static boolean agentRuns() {
    return runningAgent() != null;
  }

  private static IEclipsePreferences preferences() {
    return InstanceScope.INSTANCE.getNode(PLUGIN);
  }

  /**
   * Tells once, without blocking the workbench, how to add the agent by hand: the ini file cannot
   * be written, so the dialog that would do it is of no use. The status is logged as well; the
   * notice is remembered across restarts for the action and the agent version it was shown for, so
   * a plugin update that turns an add into an update shows it again.
   */
  private static void noticeManualSetup(
      @Nullable Path launcher, Path agent, AgentJars.Action action, @Nullable String version) {
    String key = noticeKey(action, version);
    if (noticeShown(preferences().get(MANUAL_NOTICE_FOR, null), key)) {
      return;
    }
    String message = manualNotice(launcher, agent, action == AgentJars.Action.UPDATE);
    StatusManager.getManager()
        .handle(
            new Status(IStatus.WARNING, PLUGIN, message), StatusManager.LOG | StatusManager.SHOW);
    try {
      preferences().put(MANUAL_NOTICE_FOR, key);
      preferences().flush();
    } catch (BackingStoreException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot save the choice", e);
    }
  }

  /** What a manual notice is shown for: the action and the version of the bundled agent. */
  static String noticeKey(AgentJars.Action action, @Nullable String version) {
    return action + " " + version;
  }

  /** Whether the notice stored as shown is the one due now. */
  static boolean noticeShown(@Nullable String shown, String due) {
    return due.equals(shown);
  }

  /** Whether an ini file that cannot be written leaves the user something to do by hand. */
  static boolean noticeDue(AgentJars.Action action) {
    return action != AgentJars.Action.NONE;
  }

  /** The text of the notice: the file to edit and the exact line to add to it or to replace. */
  static String manualNotice(@Nullable Path launcher, Path agent, boolean update) {
    String file =
        launcher == null
            ? "the eclipse.ini of this installation"
            : Objects.requireNonNullElse(existingIni(launcher), iniCandidates(launcher).get(0))
                .normalize()
                .toString();
    String cause = " cannot be changed from here (missing or read-only)";
    String line = EclipseIni.agentLine(agent.toString());
    return update
        ? "The GlassBox agent that runs in this Eclipse is older than the one of the installed"
            + " plugin, and "
            + file
            + cause
            + ".\n\nReplace the -javaagent: line of the GlassBox agent in "
            + file
            + " with the following and restart Eclipse:\n"
            + line
        : "The GlassBox agent is not active, and "
            + file
            + cause
            + ", so the compiler reports members opened by @GlassBox and @GlassBoxFor as not"
            + " visible in tests.\n\nAdd this line to "
            + file
            + " after -vmargs and restart Eclipse:\n"
            + line;
  }

  /** Whether the user chose not to be asked to add the agent. */
  static boolean declined() {
    return preferences().getBoolean(DECLINED, false);
  }

  /** Remembers, across restarts, that the user does not want to be asked to add the agent. */
  static void decline() {
    try {
      preferences().putBoolean(DECLINED, true);
      preferences().flush();
    } catch (BackingStoreException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot save the choice", e);
    }
  }

  /** Whether {@code eclipse.ini} already names this agent; only a restart is missing then. */
  private static boolean alreadyConfigured(Path ini, Path agent) {
    try {
      return EclipseIni.hasAgent(Files.readAllLines(ini, StandardCharsets.UTF_8), agent.toString());
    } catch (IOException e) {
      return false;
    }
  }

  /**
   * Rewrites {@code eclipse.ini} with the agent, keeping its line separator; a crash during the
   * write leaves the original file in place, since the new content lands in a temporary file that
   * replaces it only once it is complete.
   */
  static boolean install(Path ini, Path agent) {
    try {
      String text = Files.readString(ini, StandardCharsets.UTF_8);
      String separator = text.contains("\r\n") ? "\r\n" : "\n";
      List<String> lines = List.of(text.split("\r\n|\n", -1));
      boolean trailingNewline = !lines.isEmpty() && lines.get(lines.size() - 1).isEmpty();
      List<String> body = trailingNewline ? lines.subList(0, lines.size() - 1) : lines;
      List<String> withAgent = EclipseIni.withAgent(body, agent.toString());
      String content = String.join(separator, withAgent) + (trailingNewline ? separator : "");
      writeAtomically(ini, content);
      return true;
    } catch (IOException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot update " + ini, e);
      return false;
    }
  }

  private static void writeAtomically(Path target, String content) throws IOException {
    Path tmp = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".tmp");
    try {
      Files.writeString(tmp, content, StandardCharsets.UTF_8);
      copyPermissions(target, tmp);
      move(tmp, target);
    } finally {
      Files.deleteIfExists(tmp);
    }
  }

  /**
   * Gives a file the POSIX permissions of another, where the file system has them: a temporary file
   * is created readable by its owner only, and the launcher of every other user of a shared
   * installation must still read the {@code eclipse.ini} that replaces the original.
   */
  static void copyPermissions(Path from, Path to) throws IOException {
    if (Files.getFileAttributeView(from, PosixFileAttributeView.class) != null) {
      Files.setPosixFilePermissions(to, Files.getPosixFilePermissions(from));
    }
  }

  private static void move(Path source, Path target) throws IOException {
    try {
      Files.move(
          source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (AtomicMoveNotSupportedException e) {
      Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
    }
  }

  private static @Nullable Path launcher() {
    String launcher = System.getProperty("eclipse.launcher");
    return launcher == null ? null : Path.of(launcher);
  }

  /**
   * The ini files of the installation the launcher starts, best first: named after the launcher
   * (SpringToolSuite4.ini), beside it or, on macOS, in the app's {@code Eclipse} folder; then
   * {@code eclipse.ini} in both places.
   */
  static List<Path> iniCandidates(Path launcher) {
    Path directory = launcher.getParent();
    String name = launcher.getFileName().toString();
    int dot = name.lastIndexOf('.');
    String executable = dot > 0 ? name.substring(0, dot) : name;
    LinkedHashSet<Path> candidates = new LinkedHashSet<>();
    for (String ini : List.of(executable + ".ini", "eclipse.ini")) {
      candidates.add(directory.resolve(ini));
      candidates.add(directory.resolve("../Eclipse").resolve(ini));
    }
    return List.copyOf(candidates);
  }

  /** The first ini file of {@link #iniCandidates} that exists, or {@code null}. */
  static @Nullable Path existingIni(Path launcher) {
    for (Path candidate : iniCandidates(launcher)) {
      if (Files.isRegularFile(candidate)) {
        return candidate.normalize();
      }
    }
    return null;
  }

  /**
   * The ini file the launcher reads, if it can be replaced, else {@code null}: {@link #install}
   * writes the new content next to it first, so its folder must be writable as well. A read-only
   * ini is never replaced by a writable one further down the list, since the launcher ignores that
   * one.
   */
  static @Nullable Path writableIni(Path launcher) {
    Path ini = existingIni(launcher);
    return ini != null && Files.isWritable(ini) && Files.isWritable(ini.getParent()) ? ini : null;
  }

  /** The agent jar inside the plugin, or {@code null} if it cannot be located. */
  static @Nullable Path bundledAgent() {
    Bundle bundle = Platform.getBundle(PLUGIN);
    URL entry = bundle == null ? null : bundle.getEntry(AGENT);
    if (entry == null) {
      return null;
    }
    try {
      return Path.of(URIUtil.toURI(FileLocator.toFileURL(entry)));
    } catch (IOException | URISyntaxException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot locate the agent jar", e);
      return null;
    }
  }

  /**
   * Copies the agent bundled with the plugin to a stable location outside the OSGi bundle cache, so
   * {@code eclipse.ini} keeps working after an uninstall, an update or a cache clean.
   */
  private static @Nullable Path stableAgent(Path bundled) {
    try {
      Path home = Path.of(System.getProperty("user.home"));
      String fileName = "glassbox-jdt-agent-" + Platform.getBundle(PLUGIN).getVersion() + ".jar";
      return stableAgentPath(home, bundled, fileName);
    } catch (IOException e) {
      Platform.getLog(AgentSetup.class).error("GlassBox: cannot copy the agent jar", e);
      return null;
    }
  }

  /**
   * Copies {@code bundled} to {@code <home>/.glassbox/agents/<fileName>} (temp file + atomic move);
   * reuses the file already there if it is identical, so a restart does not copy again.
   */
  static Path stableAgentPath(Path home, Path bundled, String fileName) throws IOException {
    Path target = home.resolve(".glassbox").resolve("agents").resolve(fileName);
    if (Files.isRegularFile(target)
        && Files.size(target) == Files.size(bundled)
        && Files.mismatch(target, bundled) < 0) {
      return target;
    }
    Files.createDirectories(target.getParent());
    Path tmp = Files.createTempFile(target.getParent(), fileName, ".tmp");
    try {
      Files.copy(bundled, tmp, StandardCopyOption.REPLACE_EXISTING);
      move(tmp, target);
    } finally {
      Files.deleteIfExists(tmp);
    }
    return target;
  }
}
