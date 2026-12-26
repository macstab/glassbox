// Processor paths on default-compile only: each compilation gets the javac plugin where javac looks
// for it, the main one through the processor path, the test one through the provided dependency.
def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 5, Failures: 0, Errors: 0, Skipped: 0')
assert !log.contains('plug-in not found')
def options = log.readLines().findAll { it.contains('-Xplugin:GlassBox') }
assert options.any { it.contains('scope=main') }
assert options.any { it.contains('scope=test') }
true
