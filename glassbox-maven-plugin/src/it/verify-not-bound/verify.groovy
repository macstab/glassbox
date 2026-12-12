def log = new File(basedir, 'build.log').text

// maven-invoker-plugin appends every invoker.goals.N run of this IT to one shared build.log and
// runs this script once, after all of them; a plain log.contains(...) is satisfied by whichever
// run happens to produce that text, not necessarily the run the assertion is meant to check (run 1,
// plain verify, writes the failure message on its own, which would make an assertion meant for a
// later run pass regardless of what that run actually did). Split the log back into its 7 runs and
// check each one's own part.
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 8 : "expected 7 Maven invocations, found ${runs.length - 1}"

def failureMessage = 'its verify goal is not bound to any phase'

// Run 1: verify, unbound: fails before anything compiles.
assert runs[1].contains(failureMessage)

// Run 2: failOnLeak = false is the documented opt-out: the same problem is logged as a warning,
// naming the rule (GB0602) and the opt-out itself, and the build goes on instead of failing.
assert runs[2].contains('[WARNING]')
assert runs[2].contains(failureMessage)
assert runs[2].contains('-Dglassbox.failOnLeak=false')
assert runs[2].contains('[GB0602]')
assert !runs[2].contains('BUILD FAILURE')

// Run 3 and 4: clean and validate never reach package, so the verify-binding check does not run
// at all; GlassBox stays silent about it.
assert !runs[3].contains(failureMessage)
assert !runs[4].contains(failureMessage)

// Run 5 (package), run 6 (no goals, the POM's defaultGoal) and run 7 (Maven 4's before:package
// phase selector) all reach package or later with failOnLeak at its default, so all three fail
// the same way as run 1.
assert runs[5].contains(failureMessage)
assert runs[6].contains(failureMessage)
assert runs[7].contains(failureMessage)
true
