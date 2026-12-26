def log = new File(basedir, 'build.log').text
assert new File(basedir, 'target/classes/META-INF/jandex.idx').isFile()
assert log.contains('Tests run: 3, Failures: 0, Errors: 0, Skipped: 0') : 'the tests did not see target/classes as process-classes left it'
assert log.contains('GlassBox: target/classes changed after glassbox:transform ran')
// The renewed copy is still opened: CalcTest calls the private @GlassBox method.
assert new File(basedir, 'target/glassbox-classes/META-INF/jandex.idx').isFile()
assert log.contains('BUILD SUCCESS')
true
