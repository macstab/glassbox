def log = new File(basedir, 'build.log').text
assert log.contains('BUILD SUCCESS')
assert !log.contains("Failsafe's integration tests run before compilation")
true
