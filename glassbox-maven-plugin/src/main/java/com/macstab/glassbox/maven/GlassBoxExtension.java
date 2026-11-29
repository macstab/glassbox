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
 *       dependency copies to test compilation, Surefire, Failsafe and JaCoCo only, for the duration
 *       of each of those mojo executions.
 *   <li>It adds the GlassBox javac plugin to the compiler plugin of every project that uses
 *       GlassBox, unless {@code <javacPlugin>false</javacPlugin>} is configured.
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

  /** Creates the extension; Maven instantiates it. */
  public GlassBoxExtension() {}

  @Override
  public void afterProjectsRead(MavenSession session) {
    if (Boolean.parseBoolean(session.getUserProperties().getProperty("glassbox.skip"))
        || Boolean.parseBoolean(session.getSystemProperties().getProperty("glassbox.skip"))) {
      return;
    }
    boolean used = false;
    for (MavenProject project : session.getProjects()) {
      Plugin plugin = project.getPlugin(PLUGIN_KEY);
      if (plugin == null) {
        continue;
      }
      used = true;
      project.setContextValue(ACTIVE, Boolean.TRUE);
      if (!"false".equals(configValue(plugin, "javacPlugin"))) {
        JavacPluginInjector.inject(project, plugin.getVersion());
      }
    }
    if (used) {
      ExecutionListener current = session.getRequest().getExecutionListener();
      if (!(current instanceof OutputDirectorySwitch)) {
        session.getRequest().setExecutionListener(new OutputDirectorySwitch(current));
      }
    }
  }

  static String configValue(Plugin plugin, String name) {
    if (plugin.getConfiguration() instanceof Xpp3Dom configuration) {
      Xpp3Dom child = configuration.getChild(name);
      return child == null ? null : child.getValue();
    }
    return null;
  }
}
