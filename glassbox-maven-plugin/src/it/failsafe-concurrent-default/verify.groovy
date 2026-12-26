def log = new File(basedir, 'build.log').text
// Refused before anything is built, with the binding to use instead; failOnLeak does not apply.
assert log.contains("Failsafe's integration tests run before compilation")
assert log.contains('<phase>after:test</phase>')
assert log.contains('or build without -b concurrent')
assert !log.contains('compiler:3.16.0:compile')
true
