def log = new File(basedir, 'build.log').text
assert log.contains('BUILD SUCCESS')
assert !log.contains('GlassBox: skipped')
assert !log.contains('Add <extensions>true</extensions>')
assert new File(basedir, 'target/glassbox/policy.json').isFile()
assert log.contains('Tests run: 5, Failures: 0, Errors: 0, Skipped: 0')
assert log.contains('GlassBox: verified 2 archive(s)')
true
