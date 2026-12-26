def log = new File(basedir, 'build.log').text

// maven-invoker-plugin appends every run of this IT to one shared build.log; split it back.
def runs = log.split(java.util.regex.Pattern.quote('[INFO] Scanning for projects...'))
assert runs.length == 4 : "expected 3 Maven invocations, found ${runs.length - 1}"

def leakCheckOff = '[WARNING] GlassBox: [GB0602] leak verification is disabled (glassbox.failOnLeak = false)'
def testApiCheckOff = "the check that GlassBox's test API and engine stay out of the main code is disabled"

// Run 1: mvn package never reaches glassbox:verify, and still warns about both, once.
assert runs[1].contains('BUILD SUCCESS')
assert !runs[1].contains('GlassBox: verified')
assert runs[1].count(leakCheckOff) == 1
assert runs[1].count(testApiCheckOff) == 1

// Run 2: glassbox:verify runs too; still one warning each.
assert runs[2].contains('GlassBox: verified')
assert runs[2].count(leakCheckOff) == 1
assert runs[2].count(testApiCheckOff) == 1

// Run 3: both checks on, no warning.
assert runs[3].contains('GlassBox: verified')
assert !runs[3].contains('[GB0602]')
assert !runs[3].contains(testApiCheckOff)
true
