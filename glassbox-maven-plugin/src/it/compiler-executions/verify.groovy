// Compiler executions with their own compilerArgs: both compilations get the javac plugin exactly
// once, the test compilation with scope=test, and the tests run against the opened classes.
def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 5, Failures: 0, Errors: 0, Skipped: 0')
def options = log.readLines().findAll { it.contains('-Xlint:-options') && it.contains('-Xplugin:GlassBox') }
assert options.size() >= 2 : options
options.each { line -> assert line.count('-Xplugin:GlassBox') == 1 : line }
assert options.any { it.contains('scope=main') }
assert options.any { it.contains('scope=test') }
true
