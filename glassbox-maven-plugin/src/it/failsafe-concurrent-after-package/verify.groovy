def log = new File(basedir, 'build.log').text
// Refused before anything is built: after:package runs Failsafe after the jar, with no test compiled.
assert log.contains("Failsafe's integration tests run before compilation")
assert log.contains('is bound to phase after:package')
assert log.contains('<phase>after:test</phase>')
assert !log.contains('compiler:3.16.0:compile')
true
