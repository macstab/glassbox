def log = new File(basedir, 'build.log').text
assert log.contains('BUILD SUCCESS')
assert !log.contains('cannot read the policy')
assert log.contains(':policy (glassbox-policy)')
assert log.contains('Tests run: 5, Failures: 0, Errors: 0, Skipped: 0')
assert new File(basedir, 'target/glassbox/policy.json').isFile()
true
