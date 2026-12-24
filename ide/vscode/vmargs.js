// The JVM arguments of the Java language server, with or without the GlassBox agent.
'use strict';

// Quoted (paths with spaces) or plain.
const AGENT = /(^|\s)("-javaagent:[^"]*glassbox-jdt[^"]*\.jar"|-javaagent:\S*glassbox-jdt\S*\.jar)(?=\s|$)/g;

/** Splits off every GlassBox agent; other arguments stay as they are. */
function withoutAgent(vmargs) {
  return (vmargs || '').replace(AGENT, ' ').replace(/\s+/g, ' ').trim();
}

/** Adds the agent once, at the end; an older GlassBox agent is replaced. */
function withAgent(vmargs, agentPath) {
  const path = agentPath.replace(/\\/g, '/');
  const argument = /\s/.test(path) ? `"-javaagent:${path}"` : `-javaagent:${path}`;
  const rest = withoutAgent(vmargs);
  return rest ? `${rest} ${argument}` : argument;
}

// Selects a garbage collector; the JVM refuses to start with two of them.
const COLLECTOR = /^-XX:\+Use\w*GC$/;

/**
 * The arguments of {@code base}, then all those of {@code extra} in their order, so that its values
 * win as they did on their own; a collector of {@code extra} replaces the one of {@code base}.
 */
function merge(base, extra) {
  const tokens = (vmargs) => (vmargs || '').match(/"[^"]*"|\S+/g) || [];
  const added = tokens(extra);
  const selectsCollector = added.some((token) => COLLECTOR.test(token));
  const kept = tokens(base).filter((token) => !(selectsCollector && COLLECTOR.test(token)));
  return [...kept, ...added].join(' ');
}

module.exports = { withAgent, withoutAgent, merge };
