// maven-invoker-plugin appends both runs to one build.log: split it back into the runs.
def runs = new File(basedir, 'build.log').text.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 3 : "expected 2 Maven invocations, found ${runs.length - 1}"
def testCompileOfApp = { String run ->
    def app = run.substring(run.indexOf('Building app'))
    app.substring(app.indexOf(':testCompile ('))
}
assert testCompileOfApp(runs[1]).contains('Compiling 2 source files')
def second = testCompileOfApp(runs[2])
assert second.contains('Nothing to compile - all classes are up to date') : second
assert !second.contains('Compiling 2 source files')
true
