// Scheduling for requests to the Java language server: debounced per key, retried a few times
// while the server is still starting.
'use strict';

/** Schedules fn after delay; replaces the call already pending for key, if any. */
function debounce(timers, key, delay, fn) {
  cancel(timers, key);
  timers.set(
    key,
    setTimeout(() => {
      timers.delete(key);
      fn();
    }, delay),
  );
}

/** Cancels the call pending for key, if any. */
function cancel(timers, key) {
  const timer = timers.get(key);
  if (timer !== undefined) {
    clearTimeout(timer);
    timers.delete(key);
  }
}

/**
 * Retries action up to attempts times, waiting delayMs in between; the error of the last attempt
 * is thrown. For requests the language server only answers once it is ready.
 */
async function retry(action, attempts, delayMs) {
  for (let i = 0; i < attempts; i++) {
    try {
      return await action();
    } catch (e) {
      if (i === attempts - 1) throw e;
      await new Promise((r) => setTimeout(r, delayMs));
    }
  }
}

module.exports = { debounce, cancel, retry };
