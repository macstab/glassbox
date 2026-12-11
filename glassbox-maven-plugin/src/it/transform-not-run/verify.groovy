def log = new File(basedir, 'build.log').text
// surefire:test and compiler:testCompile alone: the clear message (once as [ERROR], once in the
// exception's own line), not IllegalAccessError.
assert log.count('needs the opened classes for maven-surefire-plugin:test') == 2
assert log.count('needs the opened classes for maven-compiler-plugin:testCompile') == 2
assert log.count('needs the opened classes') == 4
assert log.contains('Run `mvn test` or `mvn verify`')
true
