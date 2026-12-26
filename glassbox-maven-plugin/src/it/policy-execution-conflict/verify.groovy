def log = new File(basedir, 'build.log').text
// Two executions configure the policy differently, so no single policy applies.
assert log.contains('GlassBox: the executions transform and verify of glassbox-maven-plugin configure the policy of shop differently')
assert log.contains('plugin-level <configuration>')
true
