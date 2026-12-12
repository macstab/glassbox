// The opt-out downgrades every GB0212 finding, also the one of the javac plugin in main code.
def log = new File(basedir, 'build.log').text
assert log.contains('[GB0212] com.macstab.glassbox.api.GlassBoxFor: is GlassBox\'s test API')
assert log.contains('BUILD SUCCESS')
assert !log.contains('[ERROR]')
// The IDEs read the policy only: GB0212 is a warning there, as in the build.
assert new File(basedir, 'target/glassbox/policy.json').text =~ /"GB0212"\s*:\s*"WARN"/
true
