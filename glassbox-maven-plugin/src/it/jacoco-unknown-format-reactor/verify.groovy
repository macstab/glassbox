def log = new File(basedir, 'build.log').text
// maven-invoker-plugin appends every run of this IT to one shared build.log (see verify-phase-none).
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 3 : "expected 2 Maven invocations, found ${runs.length - 1}"

// Run 1: a fails at its own glassbox:verify, b is built and tested all the same.
assert runs[1] =~ /Failed to execute goal com\.macstab\.glassbox:glassbox-maven-plugin:[^:\s]+:verify \([^)]*\) on project a: GlassBox: Cannot translate the JaCoCo execution data/
assert runs[1].contains('JaCoCo execution data format 0x1008; GlassBox reads format 0x1007')
assert runs[1] =~ /Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: [0-9.]+ s -- in com.acme.shop.pricing.IndependentTest/
assert runs[1] =~ /glassbox:[^:\s]+:verify \([^)]*\) @ b/
assert !(runs[1] =~ /on project b:/)
assert runs[1].contains('BUILD FAILURE')

// Run 2: nothing verifies, so the translation failure is a warning about wrong coverage; the build goes on.
assert runs[2] =~ /\[WARNING\] GlassBox: Cannot translate the JaCoCo execution data/
assert runs[2].contains('coverage recorded for a is wrong')
assert runs[2].contains('BUILD SUCCESS')
true
