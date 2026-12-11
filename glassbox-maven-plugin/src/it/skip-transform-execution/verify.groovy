def log = new File(basedir, 'build.log').text
assert log.contains('GlassBox is skipped')
assert !log.contains('did not run in this build')
assert log.contains('BUILD SUCCESS')
true
