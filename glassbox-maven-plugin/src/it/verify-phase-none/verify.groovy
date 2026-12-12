def log = new File(basedir, 'build.log').text

// maven-invoker-plugin appends every run of this IT to one shared build.log; split it back into
// its 2 runs, so each assertion checks the run it is meant for (see missing-verify).
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 3 : "expected 2 Maven invocations, found ${runs.length - 1}"

def failureMessage = 'its verify goal is bound to phase none or skipped on every execution'

// Run 1: the verify execution is bound to phase none: fails before anything compiles.
assert runs[1].contains(failureMessage)
assert runs[1].contains('-Dglassbox.failOnLeak=false')
assert runs[1].contains('[GB0602]')
assert runs[1].contains('BUILD FAILURE')

// Run 2: failOnLeak = false is the documented opt-out: the same problem is a warning, the build
// goes on.
assert runs[2].contains('[WARNING]')
assert runs[2].contains(failureMessage)
assert runs[2].contains('[GB0602]')
assert !runs[2].contains('BUILD FAILURE')
true
