// glassbox.skip in the POM leaves the compiler alone: no javac plugin without its policy file.
def log = new File(basedir, 'build.log').text
assert log.contains('GlassBox is skipped')
assert log.contains('BUILD SUCCESS')
assert !new File(basedir, 'target/glassbox/policy.json').exists()
true
