def log = new File(basedir, 'build.log').text

// invoker appends every run of this IT to one shared build.log (see verify-not-bound): check each
// run's own part.
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 4 : "expected 3 Maven invocations, found ${runs.length - 1}"

// Run 1: the binding is named, the single-goal message is not used, nothing compiled.
assert runs[1].contains('its transform goal is bound to phase none on every execution')
assert runs[1].contains('Bind glassbox:transform')
assert !runs[1].contains('did not run in this build')
assert !runs[1].contains('maven-compiler-plugin:3.16.0:compile')

// Run 2 and 3: no message at all.
assert !runs[2].contains('its transform goal is bound to phase none on every execution')
assert !runs[3].contains('its transform goal is bound to phase none on every execution')
assert runs[3].contains('BUILD SUCCESS')
true
