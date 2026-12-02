// The opt-out downgrades every GB0212 finding, also the one of the javac plugin in main code.
def log = new File(basedir, 'build.log').text
assert log.contains('[GB0212] com.macstab.glassbox.api.GlassBoxFor: is GlassBox\'s test API')
assert log.contains('BUILD SUCCESS')
assert !log.contains('[ERROR]')
true
