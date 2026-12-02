def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 7, Failures: 0, Errors: 0, Skipped: 0')
assert log.contains('element(s) opened in 1 dependency copies')
assert new File(basedir, 'app/target/glassbox/libraries/entries').listFiles().size() == 1
true
