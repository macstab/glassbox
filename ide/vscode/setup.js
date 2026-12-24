// When and where the extension puts the agent into the JVM arguments of the Java language server,
// and the stable, per-user location of the agent jar it references there.
'use strict';

const fs = require('fs');
const path = require('path');
const { withAgent } = require('./vmargs');

// Quoted (paths with spaces) or plain, as vmargs.js writes it.
const AGENT = /"-javaagent:([^"]*glassbox-jdt[^"]*\.jar)"|-javaagent:(\S*glassbox-jdt\S*\.jar)/;

/** The agent path in JVM arguments, or null. */
function agentIn(vmargs) {
  const match = AGENT.exec(vmargs || '');
  return match ? match[1] || match[2] : null;
}

/** The numeric version parts of an agent path named glassbox-jdt-X.Y.Z.jar, or null. */
function versionOf(agentPath) {
  const match = /glassbox-jdt-(\d+(?:\.\d+)*)[^/\\]*\.jar$/.exec(agentPath);
  return match ? match[1].split('.').map(Number) : null;
}

/** Whether the first agent path names a version strictly below the second; false if either is unreadable. */
function isOlder(found, current) {
  const a = versionOf(found);
  const b = versionOf(current);
  if (a === null || b === null) {
    return false;
  }
  for (let i = 0; i < Math.max(a.length, b.length); i++) {
    const diff = (a[i] || 0) - (b[i] || 0);
    if (diff !== 0) {
      return diff < 0;
    }
  }
  return false;
}

/**
 * Copies the bundled agent jar to a stable location outside the extension's own (per-machine,
 * per-update) install path, so the setting does not have to be rewritten on every update: {@code
 * <home>/.glassbox/agents/<name>}; reuses the copy already there if it is identical.
 *
 * @param agentJar the agent jar bundled with the extension
 * @param name the file name to give the stable copy, including its version
 * @param home the user's home directory
 * @returns the stable path
 */
function stableAgentPath(agentJar, name, home) {
  const target = path.join(home, '.glassbox', 'agents', name);
  if (
    fs.existsSync(target) &&
    fs.statSync(target).size === fs.statSync(agentJar).size &&
    fs.readFileSync(target).equals(fs.readFileSync(agentJar))
  ) {
    return target;
  }
  fs.mkdirSync(path.dirname(target), { recursive: true });
  const tmp = `${target}.${process.pid}.tmp`;
  fs.copyFileSync(agentJar, tmp);
  fs.renameSync(tmp, target);
  return target;
}

/**
 * The value of the narrowest workspace scope that is set: it replaces the user value completely,
 * VS Code does not merge them. Undefined if neither scope sets it.
 */
function overriding(settings) {
  return settings.workspaceFolder !== undefined ? settings.workspaceFolder : settings.workspace;
}

/**
 * Whether a workspace value replaces the user value and so leaves the agent out: it holds no agent,
 * or another one (an older version's, often with the path of another machine).
 */
function overrides(settings, agent) {
  const value = overriding(settings);
  return value !== undefined && agentIn(value) !== agent;
}

/**
 * What to do on activation. The agent belongs in the user settings: a path in the workspace
 * settings is one of a single machine, and the settings file is often committed.
 *
 * @param settings {global, workspace, workspaceFolder}: the vmargs of the scopes (undefined if not
 *     set there)
 * @param agent the stable path of the agent
 * @param declined whether the user chose "Don't Ask Again"
 * @param overrideDeclined whether the user chose "Don't Ask Again" for the override of this workspace
 * @returns {action: 'none'} | {action: 'ask', move: true} | {action: 'ask', override: true}
 *     | {action: 'ask', outdated: true} | {action: 'ask'}
 */
function plan(settings, agent, declined, overrideDeclined = false) {
  const current = agent.replace(/\\/g, '/');
  if (agentIn(settings.workspace) !== null || agentIn(settings.workspaceFolder) !== null) {
    // Added there by an older version: offer to move it, whatever its path.
    return { action: 'ask', move: true };
  }
  const found = agentIn(settings.global);
  if (found !== null) {
    // Only an agent known to be older is updated, and only after asking. The same or a newer
    // version, or one whose version the name does not tell, is the user's own: leave it alone.
    if (found !== current && isOlder(found, current)) {
      return { action: 'ask', outdated: true };
    }
    return overrides(settings, agent) && !overrideDeclined ? { action: 'ask', override: true } : { action: 'none' };
  }
  return declined ? { action: 'none' } : { action: 'ask' };
}

module.exports = { plan, agentIn, overrides, overriding, stableAgentPath };
