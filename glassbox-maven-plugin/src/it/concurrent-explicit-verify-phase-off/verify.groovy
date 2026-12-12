def log = new File(basedir, 'build.log').text
assert log.contains('glassbox:verify execution leak-check is bound to phase verify')
assert log.contains('concurrent builder')
assert log.contains('[WARNING]')
assert log.contains('BUILD SUCCESS')
assert !log.contains('BUILD FAILURE')
// The phase is left as written, so the leak check does not run after the jar here.
assert !log.contains('GlassBox: verified')
true
