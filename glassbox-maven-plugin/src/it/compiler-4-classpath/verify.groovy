def log = new File(basedir, 'build.log').text
assert !log.contains('NoClassDefFoundError') : 'the javac plugin could not load its classes'
assert log.contains('Tests run: 5, Failures: 0, Errors: 0, Skipped: 0')
assert log.contains('BUILD SUCCESS')
true
