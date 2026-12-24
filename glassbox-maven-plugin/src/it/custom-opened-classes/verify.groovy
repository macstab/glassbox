def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 1, Failures: 0, Errors: 0, Skipped: 0')

def opened = new File(basedir, 'target/custom-opened/com/acme/shop/PriceCalculator.class')
assert opened.isFile()

// The marker OpenedCopies reads: relative to the project directory, since it is below it, so the
// build cache (and a relocated checkout) stay unaffected. After the location, its fingerprint:
// the main source roots the build compiled and a digest over every file below them, so an IDE
// can tell a stale copy from a fresh one.
def marker = new File(basedir, 'target/glassbox/opened-classes.location')
def lines = marker.text.readLines()
assert lines[0] == 'target/custom-opened'
assert lines[1] == 'format=4'
assert lines.contains('root=src/main/java')
assert lines.any { it.startsWith('file=src/main/java/com/acme/shop/PriceCalculator.java\t') }

// The writer (transform) and the reader (OpenedCopies) must digest the same bytes: policy.json
// itself, not a policy recomputed at a later phase, which other plugins' test source roots could
// have changed in between, then a zero byte and project.version beside it.
def policyFile = new File(basedir, 'target/glassbox/policy.json')
def versionFile = new File(basedir, 'target/glassbox/project.version')
def digested = new ByteArrayOutputStream()
digested.write(policyFile.bytes)
digested.write(0)
digested.write(versionFile.bytes)
def policyDigest = java.security.MessageDigest.getInstance('SHA-256').digest(digested.toByteArray())
def policyHex = policyDigest.collect { String.format('%02x', it & 0xFF) }.join('')
assert lines.contains('policy=' + policyHex)
true
