def log = new File(basedir, 'build.log').text

// The invoker appends every run to one build.log; split it back into its 7 runs.
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 8 : "expected 7 Maven invocations, found ${runs.length - 1}"

// surefire:test, compiler:testCompile and failsafe:integration-test alone: the clear message (once
// as [ERROR], once in the exception's own line), not IllegalAccessError.
assert log.count('the opened classes are needed for maven-surefire-plugin:test') == 2
assert log.count('the opened classes are needed for maven-compiler-plugin:testCompile') == 2
assert log.count('the opened classes are needed for maven-failsafe-plugin:integration-test') == 2
assert log.count('the opened classes are needed') == 6
assert log.contains('Run `mvn test` or `mvn verify`')

// Run 6, GlassBox switched off: no GlassBox message, the tests run unopened and fail with the real
// IllegalAccessError, exactly as without GlassBox.
assert !runs[6].contains('the opened classes are needed')
assert runs[6].contains('IllegalAccessError')
true
