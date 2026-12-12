def log = new File(basedir, 'build.log').text
assert log.contains('BUILD SUCCESS')
assert log.contains('Tests run: 2, Failures: 0, Errors: 0, Skipped: 0')
assert !log.contains('IllegalAccessError')
assert !log.contains('No tests to run')
def lines = log.readLines()
int surefire = lines.findIndexOf { it.contains(':test (default-test)') }
int failsafe = lines.findIndexOf { it =~ /failsafe:[0-9.]+:integration-test/ }
assert surefire >= 0 && failsafe > surefire
true
