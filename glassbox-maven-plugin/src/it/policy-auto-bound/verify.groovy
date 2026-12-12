def log = new File(basedir, 'build.log').text
assert log.contains('BUILD SUCCESS')
assert !log.contains('cannot read the policy')
assert log.contains(':policy (glassbox-policy)')
assert log.contains('Tests run: 5, Failures: 0, Errors: 0, Skipped: 0')
assert new File(basedir, 'target/glassbox/policy.json').isFile()
// The version is not part of the policy every compilation reads, it has a file of its own.
assert !new File(basedir, 'target/glassbox/policy.json').text.contains('projectVersion')
assert new File(basedir, 'target/glassbox/project.version').text.trim() == '1.0.0'
true
