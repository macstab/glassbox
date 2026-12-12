def log = new File(basedir, 'build.log').text

// maven-invoker-plugin appends every run of this IT to one shared build.log; split it back into
// its 3 runs, so each assertion checks the run it is meant for (see missing-verify).
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 4 : "expected 3 Maven invocations, found ${runs.length - 1}"

def failureMessage = 'its verify goal is bound to phase none or skipped on every execution'

// Run 1: the verify execution is skipped: fails before anything compiles.
assert runs[1].contains(failureMessage)
assert runs[1].contains('-Dglassbox.failOnLeak=false')
assert runs[1].contains('[GB0602]')
assert runs[1].contains('BUILD FAILURE')

// Run 2: failOnLeak = false: the same problem is a warning; the verify execution's own
// <skip>${skipLeaks}</skip> still applies, so glassbox:verify itself skips.
assert runs[2].contains('[WARNING]')
assert runs[2].contains(failureMessage)
assert runs[2].contains('[GB0602]')
assert runs[2].contains('GlassBox is skipped')
assert !runs[2].contains('GlassBox: verified')

// Run 3: -DskipLeaks=false resolves the same expression the other way; verify actually runs and
// the binding check passes.
assert !runs[3].contains(failureMessage)
assert runs[3].contains('GlassBox: verified')
true
