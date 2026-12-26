// maven-invoker-plugin appends both runs to one build.log: split it back into the runs.
def runs = new File(basedir, 'build.log').text.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 3 : "expected 2 Maven invocations, found ${runs.length - 1}"
def second = runs[2]
// The main classes were recompiled without Helper ...
assert second.contains(':compile (default-compile)')
// ... so the tests that use it are compiled again, and no longer find it.
assert second.contains(':testCompile (default-testCompile)')
assert second.contains('cannot find symbol') : second
assert !second.contains('Nothing to compile - all classes are up to date')
true
