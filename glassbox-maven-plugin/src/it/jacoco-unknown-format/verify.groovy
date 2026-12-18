def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 1, Failures: 0, Errors: 0, Skipped: 0')
assert log.contains('GlassBox: Cannot translate the JaCoCo execution data')
// Reported by the project's own glassbox:verify, not thrown from the execution listener.
assert log =~ /Failed to execute goal com\.macstab\.glassbox:glassbox-maven-plugin:[^:\s]+:verify \([^)]*\) on project shop: GlassBox: Cannot translate/
assert log.contains('JaCoCo execution data format 0x1008; GlassBox reads format 0x1007')
// Left as it is: the unknown header first, then what the agent appended.
def data = new File(basedir, 'target/jacoco.exec').bytes
assert data.length > 5
assert data[0..4] == [0x01, 0xC0, 0xC0, 0x10, 0x08].collect { it as byte }
true
