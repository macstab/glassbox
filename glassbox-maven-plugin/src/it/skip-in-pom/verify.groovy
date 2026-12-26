// glassbox.skip in the POM leaves the compiler alone: no javac plugin without its policy file.
def log = new File(basedir, 'build.log').text
assert log.contains('GlassBox: skipped (glassbox.skip)')
// skip turns the leak check off too; the extension warns about that on every build, not just
// about the javac plugin side effect above.
assert log.contains('skipped for skip-in-pom')
assert log.contains('its leak check does not run either')
assert log.contains('BUILD SUCCESS')
assert !new File(basedir, 'target/glassbox/policy.json').exists()
// skip leaves the plugin's own executions alone too: no fingerprint goal added behind its back.
assert !log.contains(':fingerprint (')
true
