def log = new File(basedir, 'build.log').text
// Allowed explicitly: the build passes, warns that the check is off, and still names the findings.
assert log.contains("the check that GlassBox's test API and engine stay out of the main code is disabled")
assert log.contains('[WARNING]')
assert log.contains('glassbox-core is on the runtime classpath of the main code')
assert log.contains('BUILD SUCCESS')
true
