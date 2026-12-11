/* (C)2026 Christian Schnapka / Macstab GmbH, SPDX-License-Identifier: Apache-2.0 */
package com.macstab.glassbox.maven;

import javax.inject.Named;
import javax.inject.Singleton;
import org.apache.maven.AbstractMavenLifecycleParticipant;
import org.apache.maven.execution.ExecutionListener;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.model.Plugin;
import org.apache.maven.project.MavenProject;
import org.codehaus.plexus.util.xml.Xpp3Dom;

/**
 * The GlassBox build extension, active when the plugin is declared with {@code
 * <extensions>true</extensions>}.
 *
 * <ul>
 *   <li>It installs {@link OutputDirectorySwitch}, which shows the opened classes and the opened
 *       dependency copies to test compilation, Surefire and Failsafe only, for the duration of each
 *       of those mojo executions, and translates the JaCoCo execution data of those test runs to
 *       the original classes.
 *   <li>It adds the GlassBox javac plugin to the compiler plugin of every project that uses
 *       GlassBox, unless {@code javacPlugin} is {@code false}; with {@code allowGlassBoxInMain} it
 *       reports test API uses in main code as warnings (GB0212).
 *   <li>A project with {@code skip} set ({@code glassbox.skip}) is left alone.
 * </ul>
 */
@Named("glassbox")
@Singleton
public class GlassBoxExtension extends AbstractMavenLifecycleParticipant {

  /** Plugin key of the GlassBox Maven plugin. */
  static final String PLUGIN_KEY = "com.macstab.glassbox:glassbox-maven-plugin";

  /** Project context key: the extension is active for this project. */
  static final String ACTIVE = "glassbox.extension.active";

  /** Project context key: absolute path of the opened classes, set by {@link TransformMojo}. */
  static final String OPENED_CLASSES = "glassbox.openedClasses";

  /**
   * Project context key: the dependency files replaced by opened copies, original to copy, both
   * absolute; set by {@link TransformMojo}.
   */
  static final String REPLACED_ENTRIES = "glassbox.replacedEntries";

  /**
   * Project context key: absolute path of the opened dependency copies, with the opened classes and
   * their originals in {@code opened/} and {@code original/}; set by {@link TransformMojo}.
   */
  static final String LIBRARIES = "glassbox.libraries";

  /** Creates the extension; Maven instantiates it. */
  public GlassBoxExtension() {}

  @Override
  public void afterProjectsRead(MavenSession session) {
    boolean used = false;
    for (MavenProject project : session.getProjects()) {
      Plugin plugin = project.getPlugin(PLUGIN_KEY);
      if (plugin == null || "true".equals(setting(session, project, plugin, "skip"))) {
        continue;
      }
      used = true;
      project.setContextValue(ACTIVE, Boolean.TRUE);
      if (!"false".equals(setting(session, project, plugin, "javacPlugin"))) {
        boolean allowMain =
            "true".equals(setting(session, project, plugin, "allowGlassBoxInMain"))
                || Boolean.parseBoolean(
                    String.valueOf(System.getenv("GLASSBOX_ALLOW_GLASSBOX_IN_MAIN")).trim());
        JavacPluginInjector.inject(project, plugin.getVersion(), allowMain);
      }
    }
    if (used) {
      ExecutionListener current = session.getRequest().getExecutionListener();
      if (!(current instanceof OutputDirectorySwitch)) {
        session.getRequest().setExecutionListener(new OutputDirectorySwitch(current));
      }
    }
  }

  /**
   * A setting of the plugin as its mojos see it: {@code -Dglassbox.<name>} on the command line, the
   * project property {@code glassbox.<name>}, or {@code <name>} in the plugin's configuration, in
   * this order of precedence.
   *
   * @return the value, or {@code null} if it is not set
   */
  static String setting(MavenSession session, MavenProject project, Plugin plugin, String name) {
    String property = "glassbox." + name;
    for (String value :
        new String[] {
          session.getUserProperties().getProperty(property),
          session.getSystemProperties().getProperty(property),
          project.getProperties().getProperty(property),
          configValue(plugin, name),
        }) {
      if (value != null && !value.isBlank()) {
        return value.trim();
      }
    }
    return null;
  }

  static String configValue(Plugin plugin, String name) {
    if (plugin.getConfiguration() instanceof Xpp3Dom configuration) {
      Xpp3Dom child = configuration.getChild(name);
      return child == null ? null : child.getValue();
    }
    return null;
  }
}
