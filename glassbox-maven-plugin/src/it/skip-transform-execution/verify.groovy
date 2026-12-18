def log = new File(basedir, 'build.log').text
assert log.contains('GlassBox: skipped (glassbox.skip)')
assert !log.contains('did not run in this build')
assert log.contains('BUILD SUCCESS')
true
