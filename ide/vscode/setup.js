// When and where the extension puts the agent into the JVM arguments of the Java language server.
'use strict';

const { withAgent } = require('./vmargs');

// Quoted (paths with spaces) or plain, as vmargs.js writes it.
const AGENT = /"-javaagent:([^"]*glassbox-jdt[^"]*\.jar)"|-javaagent:(\S*glassbox-jdt\S*\.jar)/;

/** The agent path in JVM arguments, or null. */
function agentIn(vmargs) {
  const match = AGENT.exec(vmargs || '');
  return match ? match[1] || match[2] : null;
}

/**
 * What to do on activation.
 *
 * @param settings {global, workspace}: the vmargs of both scopes (undefined if not set there)
 * @param agent the path of the bundled agent
 * @param declined whether the user chose "Never"
 * @returns {action: 'none'} | {action: 'refresh', scope, vmargs} | {action: 'ask'}
 */
function plan(settings, agent, declined) {
  const current = agent.replace(/\\/g, '/');
  for (const scope of ['workspace', 'global']) {
    const found = agentIn(settings[scope]);
    if (found !== null) {
      // The extension was updated: the agent moved with it; keep the user's choice of scope.
      return found === current
        ? { action: 'none' }
        : { action: 'refresh', scope, vmargs: withAgent(settings[scope], agent) };
    }
  }
  return declined ? { action: 'none' } : { action: 'ask' };
}

module.exports = { plan, agentIn };
