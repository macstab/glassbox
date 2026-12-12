def log = new File(basedir, 'build.log').text

// The invoker appends every run to one build.log; split it back into its runs (see verify-not-bound).
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 6 : "expected 5 Maven invocations, found ${runs.length - 1}"

def failureMessage = 'its verify goal is not bound to any phase'
assert runs[1].contains(failureMessage)
assert runs[2].contains(failureMessage)
assert runs[3].contains(failureMessage)
// Nothing was packaged, installed or deployed before the check refused.
assert !runs[1].contains('jar:jar')
assert !runs[4].contains(failureMessage)
assert !runs[5].contains(failureMessage)
true
