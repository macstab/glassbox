def log = new File(basedir, 'build.log').text
assert log.contains('its verify goal is not bound to any phase')
assert log.contains('-Dglassbox.failOnLeak=false')
assert log.contains('[GB0602]')

// Each of the 7 invoker.goals.N runs starts a fresh Maven invocation, all appended to this one
// build.log; run 1 (plain verify) already satisfies every assertion above on its own, so they
// would still pass even if run 7 (Maven 4's before:package phase selector) stopped being
// recognised as reaching package. Split the log back into its 7 runs and check run 7's own part.
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 8 : "expected 7 Maven invocations, found ${runs.length - 1}"
assert runs[7].contains('its verify goal is not bound to any phase')
true
